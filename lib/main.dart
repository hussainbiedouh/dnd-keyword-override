import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const DndOverrideApp());
}

class DndOverrideApp extends StatelessWidget {
  const DndOverrideApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'DnD Override',
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: Colors.deepPurple),
        useMaterial3: true,
      ),
      home: const HomeScreen(),
    );
  }
}

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> with WidgetsBindingObserver {
  static const _channel = MethodChannel('dnd_override/channel');

  List<String> _keywords = [];
  List<String> _suppressKeywords = [];
  bool _notifAccess = false;
  bool _serviceConnected = false;
  bool _overrideEnabled = true;
  bool _dndPolicyAccess = false;
  bool _batteryIgnored = false;
  final TextEditingController _input = TextEditingController();
  final TextEditingController _suppressInput = TextEditingController();
  final TextEditingController _testInput = TextEditingController();
  bool _loading = true;

  // Single source of truth for "access is working": granted in settings, or the
  // listener service is bound (some OEMs report the grant late or not at all).
  bool get _hasAccess => _notifAccess || _serviceConnected;
  String? _error;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _channel.invokeMethod('requestNotificationPermission');
    _refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _input.dispose();
    _suppressInput.dispose();
    _testInput.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _refresh();
    }
  }

  Future<void> _refresh() async {
    if (!mounted) return;
    setState(() => _loading = true);
    final errs = <String>[];
    try {
      final kws = await _channel.invokeMethod<List<dynamic>>('getKeywords');
      if (!mounted) return;
      setState(() => _keywords = (kws ?? []).map((e) => e.toString()).toList());
    } catch (e) {
      errs.add('keywords: $e');
    }
    try {
      final skws = await _channel.invokeMethod<List<dynamic>>('getSuppressKeywords');
      if (!mounted) return;
      setState(() => _suppressKeywords = (skws ?? []).map((e) => e.toString()).toList());
    } catch (e) {
      errs.add('suppressKeywords: $e');
    }
    try {
      final enabled = await _channel.invokeMethod<bool>('isOverrideEnabled');
      if (!mounted) return;
      setState(() => _overrideEnabled = enabled ?? true);
    } catch (e) {
      errs.add('overrideEnabled: $e');
    }
    try {
      final dndPolicy = await _channel.invokeMethod<bool>('isDndAccessGranted');
      if (!mounted) return;
      setState(() => _dndPolicyAccess = dndPolicy ?? false);
    } catch (e) {
      errs.add('dndPolicy: $e');
    }
    // Retry a few times for notification access / service connection, since
    // on Xiaomi HyperOS the service may take a moment to bind after granting.
    bool na = false;
    bool sc = false;
    for (int i = 0; i < 3; i++) {
      try {
        na = await _channel.invokeMethod<bool>('isNotificationAccessGranted') ?? false;
        sc = await _channel.invokeMethod<bool>('isServiceConnected') ?? false;
        if (na && sc) break;
      } catch (e) {
        errs.add('notifAccess: $e');
      }
      if (i < 2) await Future.delayed(const Duration(milliseconds: 500));
      if (!mounted) return;
    }
    if (!mounted) return;
    setState(() {
      _notifAccess = na;
      _serviceConnected = sc;
    });

    try {
      final bi = await _channel.invokeMethod<bool>('isIgnoringBatteryOptimizations');
      if (!mounted) return;
      setState(() => _batteryIgnored = bi ?? false);
    } catch (e) {
      errs.add('battery: $e');
    }
    if (!mounted) return;
    setState(() {
      _loading = false;
      _error = errs.isEmpty ? null : errs.join('; ');
    });
  }

  Future<void> _add() async {
    final v = _input.text.trim();
    if (v.isEmpty) return;
    try {
      await _channel.invokeMethod('addKeyword', {'keyword': v});
      _input.clear();
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Add failed: $e')));
      }
    }
  }

  Future<void> _remove(String kw) async {
    try {
      await _channel.invokeMethod('removeKeyword', {'keyword': kw});
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Remove failed: $e')));
      }
    }
  }

  Future<void> _addSuppress() async {
    final v = _suppressInput.text.trim();
    if (v.isEmpty) return;
    try {
      await _channel.invokeMethod('addSuppressKeyword', {'keyword': v});
      _suppressInput.clear();
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Add failed: $e')));
      }
    }
  }

  Future<void> _removeSuppress(String kw) async {
    try {
      await _channel.invokeMethod('removeSuppressKeyword', {'keyword': kw});
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Remove failed: $e')));
      }
    }
  }

  Future<void> _setOverrideEnabled(bool enabled) async {
    try {
      await _channel.invokeMethod('setOverrideEnabled', {'enabled': enabled});
      if (!mounted) return;
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Update failed: $e')));
      }
    }
  }

  Future<void> _openNotifSettings() async {
    try {
      await _channel.invokeMethod('openNotificationAccessSettings');
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Update failed: $e')));
      }
    }
  }

  Future<void> _requestDndPolicy() async {
    try {
      await _channel.invokeMethod('openDndAccessSettings');
      if (!mounted) return;
      await Future.delayed(const Duration(seconds: 1));
      if (!mounted) return;
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Update failed: $e')));
      }
    }
  }

  Future<void> _requestBattery() async {
    try {
      await _channel.invokeMethod('requestIgnoreBatteryOptimizations');
      if (!mounted) return;
      await Future.delayed(const Duration(seconds: 1));
      if (!mounted) return;
      await _refresh();
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Update failed: $e')));
      }
    }
  }

  Future<void> _sendTestNotification({bool ringtone = false}) async {
    if (!_overrideEnabled) {
      ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('DnD Override is disabled. Enable it first.')));
      return;
    }
    if (!_hasAccess) {
      ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Notification access not active. Enable it first (see Setup).')));
      return;
    }
    final keyword = _testInput.text.trim().isEmpty
        ? (_keywords.isNotEmpty ? _keywords.first : 'test')
        : _testInput.text.trim();
    try {
      await _channel.invokeMethod('requestNotificationPermission');
      final res = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'sendTestNotification',
        {'keyword': keyword, 'ringtone': ringtone},
      );
      if (!mounted) return;
      final matched = res?['matched'] == true;
      final posted = res?['posted'] == true;
      final suppressed = res?['suppressed'] == true;
      final msg = !_serviceConnected
          ? (posted
              ? 'Access granted and output played, but the listener service is not bound yet. Tap Refresh.'
              : 'Access granted, but the listener service is not bound yet. Tap Refresh, then try again.')
          : suppressed
              ? 'Test word "$keyword" was suppressed (matches a suppress keyword). No sound played.'
              : !matched
                  ? 'Test word "$keyword" is not in the allowed list. No sound played.'
                  : posted
                      ? 'Test word "$keyword" matched. ${ringtone ? "Ringtone" : "Notification"} played.'
                      : 'Test word "$keyword" matched but output failed (notifications may be blocked for this app).';
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg), duration: const Duration(seconds: 6)));
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Error: $e')));
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_loading && _keywords.isEmpty && !_hasAccess) {
      return const Scaffold(body: Center(child: CircularProgressIndicator()));
    }
    return Scaffold(
      appBar: AppBar(
        title: const Text('DnD Keyword Override'),
        actions: [
          IconButton(icon: const Icon(Icons.refresh), onPressed: _refresh),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          SizedBox(
            width: double.infinity,
            height: 56,
            child: FilledButton.icon(
              onPressed: () => _setOverrideEnabled(!_overrideEnabled),
              icon: Icon(_overrideEnabled ? Icons.toggle_off : Icons.toggle_on),
              label: Text(_overrideEnabled ? 'Disable DnD Override' : 'Enable DnD Override'),
            ),
          ),
          if (_error != null)
            Card(
              color: Colors.red.shade50,
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Text(_error!, style: const TextStyle(color: Colors.red, fontSize: 12)),
              ),
            ),
          const SizedBox(height: 12),
          _statusCard(),
          const SizedBox(height: 12),
          _keywordsCard(),
          const SizedBox(height: 12),
          _suppressKeywordsCard(),
          const SizedBox(height: 12),
          _testCard(),
          const SizedBox(height: 12),
          _setupCard(),
          const SizedBox(height: 12),
          _infoCard(),
        ],
      ),
    );
  }

  Widget _statusCard() {
    final ok = _hasAccess;
    return Card(
      child: ListTile(
        leading: Icon(ok && _overrideEnabled ? Icons.check_circle : Icons.error,
            color: ok && _overrideEnabled ? Colors.green : Colors.red),
        title: Text(!_overrideEnabled
            ? 'DnD Override disabled'
            : ok
                ? 'Notification access: GRANTED'
                : 'Notification access: NOT GRANTED'),
        subtitle: Text(!_overrideEnabled
            ? 'No keyword output. Persistent status and test output are off.'
            : ok
                ? (_serviceConnected
                    ? 'Service connected. Keyword output active when DnD Priority is on.'
                    : 'Access granted. Service binding... tap Refresh.')
                : 'Grant notification access to start monitoring.'),
        trailing: !_overrideEnabled
            ? null
            : ok
                ? (_serviceConnected
                    ? null
                    : TextButton(onPressed: _refresh, child: const Text('Refresh')))
                : TextButton(onPressed: _openNotifSettings, child: const Text('Grant')),
      ),
    );
  }

  Widget _keywordsCard() {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('Keywords', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16)),
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _input,
                    decoration: const InputDecoration(
                      hintText: 'Enter keyword (e.g. Mom, urgent)',
                      border: OutlineInputBorder(),
                    ),
                    onSubmitted: (_) => _add(),
                  ),
                ),
                const SizedBox(width: 8),
                ElevatedButton(onPressed: _add, child: const Text('Add')),
              ],
            ),
            const SizedBox(height: 12),
            if (_keywords.isEmpty)
              const Text('No keywords yet. Add at least one.',
                  style: TextStyle(color: Colors.grey))
            else
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: _keywords
                    .map((k) => Chip(
                          label: Text(k),
                          onDeleted: () => _remove(k),
                        ))
                    .toList(),
              ),
          ],
        ),
      ),
    );
  }

  Widget _suppressKeywordsCard() {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('Suppress keywords', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16)),
            const SizedBox(height: 8),
            const Text(
              'If any of these appear, the notification will NOT override DnD (even if a trigger keyword matches).',
              style: TextStyle(fontSize: 12, color: Colors.grey),
            ),
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: TextField(
                    controller: _suppressInput,
                    decoration: const InputDecoration(
                      hintText: 'Enter suppress keyword (e.g. eggs)',
                      border: OutlineInputBorder(),
                    ),
                    onSubmitted: (_) => _addSuppress(),
                  ),
                ),
                const SizedBox(width: 8),
                ElevatedButton(onPressed: _addSuppress, child: const Text('Add')),
              ],
            ),
            const SizedBox(height: 12),
            if (_suppressKeywords.isEmpty)
              const Text('No suppress keywords.', style: TextStyle(color: Colors.grey))
            else
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: _suppressKeywords
                    .map((k) => Chip(
                          label: Text(k),
                          onDeleted: () => _removeSuppress(k),
                        ))
                    .toList(),
              ),
          ],
        ),
      ),
    );
  }

  Widget _testCard() {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('Test override', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16)),
            const SizedBox(height: 8),
            TextField(
              controller: _testInput,
              decoration: const InputDecoration(
                hintText: 'Custom test word (optional, uses first keyword if empty)',
                border: OutlineInputBorder(),
              ),
            ),
            const SizedBox(height: 8),
            Row(
              children: [
                Expanded(
                  child: ElevatedButton.icon(
                    onPressed: () => _sendTestNotification(),
                    icon: const Icon(Icons.notifications_active),
                    label: const Text('Send test notification'),
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: OutlinedButton.icon(
                    onPressed: () => _sendTestNotification(ringtone: true),
                    icon: const Icon(Icons.ring_volume),
                    label: const Text('Ringtone test'),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _setupCard() {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text('Setup (Xiaomi HyperOS)', style: TextStyle(fontWeight: FontWeight.bold, fontSize: 16)),
            const SizedBox(height: 8),
            _setupRow('Notification access', _hasAccess, _openNotifSettings),
            _setupRow('DnD policy access', _dndPolicyAccess, _requestDndPolicy),
            _setupRow('Battery optimization ignored', _batteryIgnored, _requestBattery),
            const SizedBox(height: 8),
            const Text(
              'Also enable Auto-start and disable battery restrictions for this app in HyperOS Security / Battery settings, '
              'otherwise the service may be killed in background.',
              style: TextStyle(fontSize: 12, color: Colors.grey),
            ),
          ],
        ),
      ),
    );
  }

  Widget _setupRow(String label, bool ok, VoidCallback action) {
    return ListTile(
      contentPadding: EdgeInsets.zero,
      leading: Icon(ok ? Icons.check_circle : Icons.radio_button_unchecked,
          color: ok ? Colors.green : Colors.orange),
      title: Text(label),
      trailing: ok ? null : TextButton(onPressed: action, child: const Text('Fix')),
    );
  }

  Widget _infoCard() {
    return const Card(
      child: Padding(
        padding: EdgeInsets.all(16),
        child: Text(
          'When DnD Priority mode is active, incoming notifications are checked for keywords. '
          'A matching notification sends transient DnD Override output, plays sound + vibration, and wakes the screen. '
          'Keyword matching is case-insensitive and uses contains. '
          'Suppress keywords win over trigger keywords.\n\n'
          'Persistent status appears only when DnD Override is enabled, the service is connected, and DnD Priority is active. '
          'It is removed when any condition is false. DnD policy access is required for bypass-DnD output. '
          'Test output uses the transient DnD Override channel; ringtone test plays the default ringtone.',
          style: TextStyle(fontSize: 13),
        ),
      ),
    );
  }
}
