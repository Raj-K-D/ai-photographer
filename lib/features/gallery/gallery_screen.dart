import 'dart:io';

import 'package:ai_photographer/core/bridge/camera_bridge.g.dart';
import 'package:ai_photographer/features/camera/application/camera_controller.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

class GalleryScreen extends ConsumerStatefulWidget {
  const GalleryScreen({super.key});

  @override
  ConsumerState<GalleryScreen> createState() => _GalleryScreenState();
}

class _GalleryScreenState extends ConsumerState<GalleryScreen> {
  static const _moods = [
    (BridgeMood.auto, 'Auto'),
    (BridgeMood.natural, 'Natural'),
    (BridgeMood.studio, 'Studio'),
    (BridgeMood.cozy, 'Cozy'),
    (BridgeMood.bw, 'B&W'),
  ];

  bool _showOriginal = false;
  BridgeMood? _editMood;
  double _exp = 0.0;
  double _con = 0.0;
  double _sat = 0.0;
  double _warm = 0.0;
  int _rev = 0;

  @override
  Widget build(BuildContext context) {
    final captures = ref.watch(cameraControllerProvider).captures;
    final ctrl = ref.read(cameraControllerProvider.notifier);

    return Scaffold(
      appBar: AppBar(
        title: Text(_showOriginal ? 'Untouched Original' : 'AI Processed'),
        actions: [
          TextButton(
            onPressed: () => setState(() => _showOriginal = !_showOriginal),
            child: Text(_showOriginal ? 'Show After' : 'Show Original'),
          ),
        ],
      ),
      body: captures.isEmpty
          ? const Center(child: Text('No photos captured in this session yet.'))
          : ListView.builder(
              itemCount: captures.length,
              itemBuilder: (_, i) {
                final c = captures[i];
                final path = _showOriginal ? c.originalPath : c.processedPath;
                final activeMood = _editMood ?? c.moodApplied;
                return Card(
                  margin: const EdgeInsets.all(12),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      if (File(path).existsSync())
                        Image.file(File(path), key: ValueKey('$path-$_rev'), fit: BoxFit.cover),
                      Padding(
                        padding: const EdgeInsets.all(10),
                        child: Text(
                          '${c.width}×${c.height} · ${c.systemUsed.name.toUpperCase()} (${c.qualityModeUsed.name.toUpperCase()}) · ${c.moodApplied.name.toUpperCase()}',
                          style: const TextStyle(fontSize: 12),
                        ),
                      ),
                      if (i == 0 && !_showOriginal) ...[
                        SizedBox(
                          height: 40,
                          child: ListView.separated(
                            scrollDirection: Axis.horizontal,
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                            itemCount: _moods.length,
                            separatorBuilder: (_, __) => const SizedBox(width: 6),
                            itemBuilder: (_, mIdx) {
                              final (mood, label) = _moods[mIdx];
                              return ChoiceChip(
                                label: Text(label),
                                selected: activeMood == mood,
                                onSelected: (_) => setState(() => _editMood = mood),
                              );
                            },
                          ),
                        ),
                        _slider('Exposure', _exp, -0.5, 0.5, (v) => setState(() => _exp = v)),
                        _slider('Contrast', _con, -0.3, 0.4, (v) => setState(() => _con = v)),
                        _slider('Color', _sat, -0.5, 0.5, (v) => setState(() => _sat = v)),
                        _slider('Warmth', _warm, -0.4, 0.4, (v) => setState(() => _warm = v)),
                        Padding(
                          padding: const EdgeInsets.fromLTRB(10, 0, 10, 10),
                          child: FilledButton(
                            onPressed: () async {
                              await ctrl.reprocessPhoto(
                                CaptureEditDto(
                                  photoId: c.photoId,
                                  mood: activeMood,
                                  exposureOffset: _exp,
                                  contrastOffset: _con,
                                  saturationOffset: _sat,
                                  warmthOffset: _warm,
                                ),
                              );
                              if (mounted) setState(() => _rev++);
                            },
                            child: const Text('Apply Non-Destructive Edit'),
                          ),
                        ),
                      ],
                    ],
                  ),
                );
              },
            ),
    );
  }

  Widget _slider(String label, double val, double min, double max, ValueChanged<double> onChanged) {
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 10),
      child: Row(
        children: [
          SizedBox(width: 68, child: Text(label, style: const TextStyle(fontSize: 12))),
          Expanded(child: Slider(value: val, min: min, max: max, onChanged: onChanged)),
        ],
      ),
    );
  }
}
