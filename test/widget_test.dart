import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:dnd_override/main.dart';

const _channel = MethodChannel('dnd_override/channel');

void _mockChannel(
  WidgetTester tester, {
  required bool overrideEnabled,
  required List<MethodCall> calls,
  bool testMatched = true,
  bool notifAccess = true,
  bool serviceConnected = true,
  List<String> suppressKeywords = const <String>[],
  bool testSuppressed = false,
}) {
  final suppress = suppressKeywords.toList();
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
    calls.add(call);
    switch (call.method) {
      case 'getKeywords':
        return <String>[];
      case 'getSuppressKeywords':
        return suppress.toList();
      case 'addSuppressKeyword':
        final kw = (call.arguments as Map)['keyword'] as String;
        suppress.add(kw);
        return suppress.toList();
      case 'removeSuppressKeyword':
        final kw = (call.arguments as Map)['keyword'] as String;
        suppress.remove(kw);
        return suppress.toList();
      case 'isOverrideEnabled':
        return overrideEnabled;
      case 'isDndAccessGranted':
        return false;
      case 'isNotificationAccessGranted':
        return notifAccess;
      case 'isServiceConnected':
        return serviceConnected;
      case 'isIgnoringBatteryOptimizations':
        return true;
      case 'requestNotificationPermission':
        return true;
      case 'sendTestNotification':
        return <String, dynamic>{'matched': testMatched, 'posted': testMatched, 'suppressed': testSuppressed};
    }
    return null;
  });
  addTearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
  });
}

void main() {
  testWidgets('app builds', (WidgetTester tester) async {
    await tester.pumpWidget(const DndOverrideApp());
    expect(find.byType(MaterialApp), findsOneWidget);
  });

  testWidgets('overrideToggleAtTop', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: true, calls: calls);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pumpAndSettle();

    final listView = tester.widget<ListView>(find.byType(ListView));
    final children = (listView.childrenDelegate as SliverChildListDelegate).children;
    expect(children.first, isA<SizedBox>());
    final sizedBox = children.first as SizedBox;
    expect(sizedBox.width, double.infinity);
    expect(sizedBox.height, 56);
    expect(sizedBox.child, isA<FilledButton>());
    expect(find.text('Disable DnD Override'), findsOneWidget);
  });


  testWidgets('DnD policy rejection shows snackbar', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: true, calls: calls);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pumpAndSettle();

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'openDndAccessSettings') {
        throw PlatformException(code: 'denied', message: 'DnD policy rejected');
      }
      return null;
    });

    final title = find.text('DnD policy access');
    await tester.scrollUntilVisible(title, 200, scrollable: find.byType(Scrollable).first);
    final listTile = find.ancestor(of: title, matching: find.byType(ListTile)).first;
    final fix = find.descendant(of: listTile, matching: find.text('Fix'));
    await tester.tap(fix);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));

    expect(find.byType(SnackBar), findsOneWidget);
    expect(find.textContaining('Update failed'), findsOneWidget);
  });

  testWidgets('disabled test no output', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: false, calls: calls);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pumpAndSettle();
    expect(find.text('Enable DnD Override'), findsOneWidget);
    calls.clear();

    final sendTest = find.text('Send test notification');
    await tester.scrollUntilVisible(sendTest, 200, scrollable: find.byType(Scrollable).first);
    await tester.pumpAndSettle();
    await tester.tap(sendTest);
    await tester.pump();

    final ringtoneTest = find.text('Ringtone test');
    await tester.scrollUntilVisible(ringtoneTest, 200, scrollable: find.byType(Scrollable).first);
    await tester.pumpAndSettle();
    await tester.tap(ringtoneTest);
    await tester.pump();

    final outputCalls = calls.where((call) =>
        call.method == 'sendTestNotification' ||
        call.method == 'playRingtoneOnly' ||
        call.method == 'playTestRingtone' ||
        call.method == 'playTestSound');
    expect(outputCalls, isEmpty);
  });

  testWidgets('test toast reflects match result', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: true, calls: calls, testMatched: true);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pumpAndSettle();

    final sendTest = find.text('Send test notification');
    await tester.scrollUntilVisible(sendTest, 200, scrollable: find.byType(Scrollable).first);
    await tester.pumpAndSettle();
    await tester.tap(sendTest);
    await tester.pumpAndSettle();

    expect(find.textContaining('matched.'), findsOneWidget);
    expect(find.textContaining('not in the allowed list'), findsNothing);
  });

  testWidgets('suppress keywords card renders and add invokes channel', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: true, calls: calls);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pumpAndSettle();

    expect(find.text('Suppress keywords'), findsOneWidget);
    expect(find.text('If any of these appear, the notification will NOT override DnD (even if a trigger keyword matches).'), findsOneWidget);

    await tester.enterText(find.byType(TextField).at(1), 'eggs');
    await tester.tap(find.text('Add').at(1));
    await tester.pumpAndSettle();

    expect(calls.any((c) => c.method == 'addSuppressKeyword' && (c.arguments as Map)['keyword'] == 'eggs'), isTrue);
  });

  testWidgets('access granted but service not bound reports not bound', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: true, calls: calls, notifAccess: true, serviceConnected: false);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pump(const Duration(milliseconds: 2000));
    await tester.pumpAndSettle();

    expect(find.textContaining('NOT GRANTED'), findsNothing);

    final sendTest = find.text('Send test notification');
    await tester.scrollUntilVisible(sendTest, 200, scrollable: find.byType(Scrollable).first);
    await tester.pumpAndSettle();
    await tester.tap(sendTest);
    await tester.pumpAndSettle();

    expect(find.textContaining('not bound'), findsOneWidget);
    expect(find.textContaining('not active'), findsNothing);
  });

  testWidgets('no access shows not active and never calls sendTestNotification', (WidgetTester tester) async {
    final calls = <MethodCall>[];
    _mockChannel(tester, overrideEnabled: true, calls: calls, notifAccess: false, serviceConnected: false);
    await tester.pumpWidget(const DndOverrideApp());
    await tester.pump(const Duration(milliseconds: 2000));
    await tester.pumpAndSettle();

    calls.clear();
    final sendTest = find.text('Send test notification');
    await tester.scrollUntilVisible(sendTest, 200, scrollable: find.byType(Scrollable).first);
    await tester.pumpAndSettle();
    await tester.tap(sendTest);
    await tester.pumpAndSettle();

    expect(find.textContaining('Notification access not active'), findsOneWidget);
    expect(calls.where((call) => call.method == 'sendTestNotification'), isEmpty);
  });
}
