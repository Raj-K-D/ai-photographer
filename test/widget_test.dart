import 'package:ai_photographer/app.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  testWidgets('AiPhotographerApp renders onboarding root', (tester) async {
    await tester.pumpWidget(const ProviderScope(child: AiPhotographerApp()));
    expect(find.byType(AiPhotographerApp), findsOneWidget);
  });
}
