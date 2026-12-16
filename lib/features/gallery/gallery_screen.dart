import 'dart:io';

import 'package:ai_photographer/features/camera/application/camera_controller.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

class GalleryScreen extends ConsumerStatefulWidget {
  const GalleryScreen({super.key});

  @override
  ConsumerState<GalleryScreen> createState() => _GalleryScreenState();
}

class _GalleryScreenState extends ConsumerState<GalleryScreen> {
  bool _showOriginal = false;

  @override
  Widget build(BuildContext context) {
    final captures = ref.watch(cameraControllerProvider).captures;
    return Scaffold(
      appBar: AppBar(
        title: Text(_showOriginal ? 'Untouched Original' : 'Processed Output'),
        actions: [
          TextButton(
            onPressed: () => setState(() => _showOriginal = !_showOriginal),
            child: Text(_showOriginal ? 'Show Processed' : 'Show Original'),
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
                return Card(
                  margin: const EdgeInsets.all(12),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      if (File(path).existsSync()) Image.file(File(path), fit: BoxFit.cover),
                      Padding(
                        padding: const EdgeInsets.all(10),
                        child: Text(
                          '${c.width}×${c.height} · ${c.systemUsed.name.toUpperCase()} (${c.qualityModeUsed.name.toUpperCase()})\n$path',
                          style: const TextStyle(fontSize: 12),
                        ),
                      ),
                    ],
                  ),
                );
              },
            ),
    );
  }
}
