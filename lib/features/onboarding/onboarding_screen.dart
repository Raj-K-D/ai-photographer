import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';
import 'package:permission_handler/permission_handler.dart';

class OnboardingScreen extends StatefulWidget {
  const OnboardingScreen({super.key});

  @override
  State<OnboardingScreen> createState() => _OnboardingScreenState();
}

class _OnboardingScreenState extends State<OnboardingScreen> {
  bool _checking = true;

  @override
  void initState() {
    super.initState();
    _check();
  }

  Future<void> _check() async {
    final status = await Permission.camera.status;
    if (status.isGranted && mounted) {
      context.go('/camera');
      return;
    }
    if (mounted) setState(() => _checking = false);
  }

  Future<void> _request() async {
    final status = await Permission.camera.request();
    if (status.isGranted && mounted) context.go('/camera');
  }

  @override
  Widget build(BuildContext context) {
    if (_checking) {
      return const Scaffold(body: Center(child: CircularProgressIndicator()));
    }
    return Scaffold(
      body: Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Text('AI Photographer', style: TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
              const SizedBox(height: 12),
              const Text('Grant camera access to start.', textAlign: TextAlign.center),
              const SizedBox(height: 20),
              FilledButton(onPressed: _request, child: const Text('Allow Camera')),
            ],
          ),
        ),
      ),
    );
  }
}
