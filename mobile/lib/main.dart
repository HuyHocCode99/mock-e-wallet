import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'app/app.dart';

void main() {
  runApp(
    ProviderScope(
      // Riverpod 3 retries failed providers automatically. For API calls that is wrong
      // (a 403/422 will not fix itself): the user retries explicitly instead.
      retry: (retryCount, error) => null,
      child: const MockWalletApp(),
    ),
  );
}
