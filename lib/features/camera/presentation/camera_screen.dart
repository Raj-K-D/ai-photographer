import 'package:ai_photographer/core/bridge/camera_bridge.g.dart';
import 'package:ai_photographer/features/camera/application/camera_controller.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

class CameraScreen extends ConsumerStatefulWidget {
  const CameraScreen({super.key, this.autoInitialize = true});

  final bool autoInitialize;

  @override
  ConsumerState<CameraScreen> createState() => _CameraScreenState();
}

class _CameraScreenState extends ConsumerState<CameraScreen> {
  static const _moods = [
    (BridgeMood.auto, 'Auto'),
    (BridgeMood.natural, 'Natural'),
    (BridgeMood.studio, 'Studio'),
    (BridgeMood.cozy, 'Cozy'),
    (BridgeMood.bw, 'B&W'),
  ];

  @override
  void initState() {
    super.initState();
    if (widget.autoInitialize) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        ref.read(cameraControllerProvider.notifier).initialize(1080, 1440);
      });
    }
  }

  BridgeHdrMode _nextHdr(BridgeHdrMode current) => switch (current) {
        BridgeHdrMode.auto => BridgeHdrMode.on,
        BridgeHdrMode.on => BridgeHdrMode.off,
        BridgeHdrMode.off => BridgeHdrMode.auto,
      };

  String _hdrLabel(BridgeHdrMode mode) => switch (mode) {
        BridgeHdrMode.auto => 'HDR Auto',
        BridgeHdrMode.on => 'HDR On',
        BridgeHdrMode.off => 'HDR Off',
      };

  @override
  Widget build(BuildContext context) {
    final s = ref.watch(cameraControllerProvider);
    final ctrl = ref.read(cameraControllerProvider.notifier);
    final caps = s.capabilities;
    final metrics = s.metrics;
    final sysText = caps?.processingSystem.name.toUpperCase() ?? 'PROBING';
    final modeText = (metrics?.qualityMode ?? caps?.qualityMode)?.name.toUpperCase() ?? 'FULL';
    final fpsText = metrics != null ? '${metrics.previewFps.toStringAsFixed(0)} FPS' : '-- FPS';

    return Scaffold(
      backgroundColor: Colors.black,
      body: SafeArea(
        child: Column(
          children: [
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
              child: Row(
                children: [
                  Expanded(
                    child: Align(
                      alignment: Alignment.centerLeft,
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                        decoration: BoxDecoration(
                          color: Colors.white12,
                          borderRadius: BorderRadius.circular(16),
                        ),
                        child: Text(
                          '$sysText · $modeText · $fpsText',
                          overflow: TextOverflow.ellipsis,
                          maxLines: 1,
                          style: const TextStyle(color: Colors.white, fontSize: 11.5),
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(width: 6),
                  TextButton(
                    onPressed: ctrl.toggleRawPreviewBypass,
                    style: TextButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                      minimumSize: Size.zero,
                      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                    ),
                    child: Text(
                      s.prefs.rawPreviewBypass ? 'RAW' : 'AI',
                      style: TextStyle(
                        color: s.prefs.rawPreviewBypass ? Colors.white70 : Colors.lightGreenAccent,
                      ),
                    ),
                  ),
                  TextButton(
                    onPressed: () => ctrl.setHdrMode(_nextHdr(s.prefs.hdrMode)),
                    style: TextButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                      minimumSize: Size.zero,
                      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                    ),
                    child: Text(_hdrLabel(s.prefs.hdrMode), style: const TextStyle(color: Colors.amber)),
                  ),
                ],
              ),
            ),
            Expanded(
              child: Center(
                child: AspectRatio(
                  aspectRatio: 3 / 4,
                  child: LayoutBuilder(
                    builder: (context, constraints) => GestureDetector(
                      onTapDown: (d) {
                        final nx = (d.localPosition.dx / constraints.maxWidth).clamp(0.0, 1.0);
                        final ny = (d.localPosition.dy / constraints.maxHeight).clamp(0.0, 1.0);
                        ctrl.setFocusPoint(nx, ny);
                      },
                      child: s.textureId != null
                          ? Texture(textureId: s.textureId!)
                          : const Center(child: CircularProgressIndicator()),
                    ),
                  ),
                ),
              ),
            ),
            if (s.aiTelemetry != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    Text(
                      '${s.aiTelemetry!.sceneLabel} · ${caps?.featureSummary ?? ''}',
                      style: const TextStyle(color: Colors.white70, fontSize: 11),
                    ),
                    if ((caps?.maxZoomRatio ?? 1.0) >= 2.0) ...[
                      const SizedBox(width: 10),
                      GestureDetector(
                        onTap: () => ctrl.setZoom(1.0),
                        child: const Text('1x', style: TextStyle(color: Colors.white, fontSize: 11)),
                      ),
                      const SizedBox(width: 8),
                      GestureDetector(
                        onTap: () => ctrl.setZoom(2.0),
                        child: const Text('2x', style: TextStyle(color: Colors.amber, fontSize: 11)),
                      ),
                    ],
                  ],
                ),
              ),
            SizedBox(
              height: 40,
              child: ListView.separated(
                scrollDirection: Axis.horizontal,
                padding: const EdgeInsets.symmetric(horizontal: 12),
                itemCount: _moods.length,
                separatorBuilder: (_, __) => const SizedBox(width: 8),
                itemBuilder: (_, i) {
                  final (mood, label) = _moods[i];
                  return ChoiceChip(
                    label: Text(label),
                    selected: s.prefs.mood == mood,
                    onSelected: (_) => ctrl.setMood(mood),
                  );
                },
              ),
            ),
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 16),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  IconButton(
                    onPressed: () => context.push('/gallery'),
                    icon: const Icon(Icons.photo_library_outlined, color: Colors.white),
                  ),
                  GestureDetector(
                    onTap: s.isCapturing ? null : ctrl.capturePhoto,
                    child: Container(
                      width: 68,
                      height: 68,
                      decoration: BoxDecoration(
                        shape: BoxShape.circle,
                        border: Border.all(color: Colors.white, width: 4),
                        color: s.isCapturing ? Colors.white38 : Colors.white,
                      ),
                    ),
                  ),
                  IconButton(
                    onPressed: ctrl.switchLens,
                    icon: const Icon(Icons.cameraswitch_outlined, color: Colors.white),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
