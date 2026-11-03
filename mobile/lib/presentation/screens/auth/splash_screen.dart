import 'package:flutter/material.dart';

import '../../widgets/common.dart';

class SplashScreen extends StatelessWidget {
  const SplashScreen({super.key});

  @override
  Widget build(BuildContext context) {
    return const Scaffold(
      body: Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            BrandLogo(size: 84),
            SizedBox(height: 20),
            Text('Mock E-Wallet', style: TextStyle(fontSize: 22, fontWeight: FontWeight.w700)),
            SizedBox(height: 24),
            SizedBox(width: 26, height: 26, child: CircularProgressIndicator(strokeWidth: 2.6)),
          ],
        ),
      ),
    );
  }
}
