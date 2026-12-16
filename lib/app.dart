import 'package:ai_photographer/features/camera/presentation/camera_screen.dart';
import 'package:ai_photographer/features/gallery/gallery_screen.dart';
import 'package:ai_photographer/features/onboarding/onboarding_screen.dart';
import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

final _router = GoRouter(
  initialLocation: '/onboarding',
  routes: [
    GoRoute(path: '/onboarding', builder: (_, __) => const OnboardingScreen()),
    GoRoute(path: '/camera', builder: (_, __) => const CameraScreen()),
    GoRoute(path: '/gallery', builder: (_, __) => const GalleryScreen()),
  ],
);

class AiPhotographerApp extends StatelessWidget {
  const AiPhotographerApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp.router(
      title: 'AI Photographer',
      theme: ThemeData.dark(useMaterial3: true),
      routerConfig: _router,
    );
  }
}
