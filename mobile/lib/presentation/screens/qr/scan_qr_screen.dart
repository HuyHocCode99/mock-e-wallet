import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:mobile_scanner/mobile_scanner.dart';

import '../../../app/theme.dart';
import '../../../data/api/api_error.dart';
import '../../../domain/models/models.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';

/// mobile_scanner has camera support on Android, iOS, macOS and web only.
bool get cameraScanSupported =>
    kIsWeb || const {TargetPlatform.android, TargetPlatform.iOS, TargetPlatform.macOS}.contains(defaultTargetPlatform);

/// Scan (or paste) a payment QR -> server verifies the signature -> pre-fill the transfer form.
/// Nothing here moves money: the transfer screen still asks for PIN (and OTP).
class ScanQrScreen extends ConsumerStatefulWidget {
  const ScanQrScreen({super.key});

  @override
  ConsumerState<ScanQrScreen> createState() => _ScanQrScreenState();
}

class _ScanQrScreenState extends ConsumerState<ScanQrScreen> {
  MobileScannerController? _camera;
  final _manual = TextEditingController();
  bool _busy = false;
  bool _manualMode = !cameraScanSupported;
  String? _error;

  @override
  void initState() {
    super.initState();
    if (cameraScanSupported) {
      _camera = MobileScannerController(
        formats: const [BarcodeFormat.qrCode],
        detectionSpeed: DetectionSpeed.noDuplicates,
      );
    }
  }

  @override
  void dispose() {
    _camera?.dispose();
    _manual.dispose();
    super.dispose();
  }

  void _onDetect(BarcodeCapture capture) {
    final value = capture.barcodes.map((b) => b.rawValue).whereType<String>().firstOrNull;
    if (value != null) _handle(value);
  }

  Future<void> _handle(String payload) async {
    if (_busy || payload.trim().isEmpty) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    await _camera?.stop();
    try {
      final v = await ref.read(walletRepositoryProvider).verifyQr(payload.trim());
      if (!mounted) return;
      HapticFeedback.mediumImpact();
      final proceed = await showModalBottomSheet<bool>(
        context: context,
        useRootNavigator: true, // above the shell's bottom navigation bar
        useSafeArea: true,
        builder: (_) => _ResultSheet(v),
      );
      if (!mounted) return;
      if (proceed == true) {
        context.go(
          '/transfer',
          extra: TransferPrefill(receiverPhone: v.receiverPhone, amount: v.amount, note: v.note),
        );
        return;
      }
    } on ApiError catch (e) {
      if (mounted) setState(() => _error = e.message);
    }
    if (!mounted) return;
    setState(() => _busy = false);
    if (!_manualMode) await _camera?.start();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Quét mã QR'),
        actions: [
          if (cameraScanSupported)
            IconButton(
              tooltip: _manualMode ? 'Dùng camera' : 'Nhập mã thủ công',
              icon: Icon(_manualMode ? Icons.qr_code_scanner_rounded : Icons.keyboard_rounded),
              onPressed: () async {
                setState(() {
                  _manualMode = !_manualMode;
                  _error = null;
                });
                _manualMode ? await _camera?.stop() : await _camera?.start();
              },
            ),
        ],
      ),
      body: SafeArea(child: _manualMode ? _buildManual(context) : _buildCamera(context)),
    );
  }

  Widget _buildCamera(BuildContext context) {
    return Stack(
      fit: StackFit.expand,
      children: [
        ClipRRect(
          borderRadius: BorderRadius.circular(28),
          child: MobileScanner(
            controller: _camera,
            onDetect: _onDetect,
            errorBuilder: (context, error) => _CameraUnavailable(onManual: () => setState(() => _manualMode = true)),
            // Only drawn while the preview is visible (not over the "no camera" message).
            overlayBuilder: (context, constraints) => IgnorePointer(
              child: Stack(
                fit: StackFit.expand,
                children: [
                  CustomPaint(painter: _FramePainter(color: Colors.white)),
                  Positioned(
                    left: 24,
                    right: 24,
                    bottom: 28,
                    child: Center(
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
                        decoration: BoxDecoration(color: Colors.black54, borderRadius: BorderRadius.circular(99)),
                        child: const Text('Đưa mã QR vào trong khung', style: TextStyle(color: Colors.white)),
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
        Positioned(
          left: 24,
          right: 24,
          bottom: 84,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (_busy) const CircularProgressIndicator(color: Colors.white),
              if (_error != null) ErrorBanner(message: _error!),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildManual(BuildContext context) {
    final theme = Theme.of(context);
    return ListView(
      padding: const EdgeInsets.all(20),
      children: [
        Container(
          height: 150,
          decoration: BoxDecoration(gradient: AppColors.brandGradient, borderRadius: BorderRadius.circular(28)),
          child: const Center(child: Icon(Icons.qr_code_2_rounded, color: Colors.white, size: 84)),
        ),
        const SizedBox(height: 20),
        Text(
          cameraScanSupported ? 'Nhập mã QR thủ công' : 'Thiết bị này chưa quét được bằng camera',
          style: theme.textTheme.titleMedium,
        ),
        const SizedBox(height: 6),
        Text(
          'Dán chuỗi mã QR (người nhận bấm "Sao chép mã" trong mục QR của tôi). '
          'Máy chủ sẽ kiểm tra chữ ký trước khi điền sẵn thông tin chuyển tiền.',
          style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant, height: 1.45),
        ),
        const SizedBox(height: 16),
        TextField(
          controller: _manual,
          minLines: 3,
          maxLines: 5,
          onChanged: (_) => setState(() => _error = null),
          decoration: InputDecoration(
            labelText: 'Chuỗi mã QR',
            alignLabelWithHint: true,
            suffixIcon: IconButton(
              tooltip: 'Dán',
              icon: const Icon(Icons.content_paste_rounded),
              onPressed: () async {
                final data = await Clipboard.getData(Clipboard.kTextPlain);
                if (data?.text != null) setState(() => _manual.text = data!.text!);
              },
            ),
          ),
        ),
        if (_error != null) ...[const SizedBox(height: 12), ErrorBanner(message: _error!)],
        const SizedBox(height: 20),
        PrimaryButton(
          label: 'Kiểm tra mã',
          icon: Icons.verified_rounded,
          loading: _busy,
          onPressed: _manual.text.trim().isEmpty ? null : () => _handle(_manual.text),
        ),
      ],
    );
  }
}

class _ResultSheet extends StatelessWidget {
  const _ResultSheet(this.v);
  final QrVerification v;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          CircleAvatar(
            radius: 32,
            backgroundColor: scheme.primaryContainer,
            child: Icon(Icons.person_rounded, size: 34, color: scheme.primary),
          ),
          const SizedBox(height: 12),
          Text(v.receiverPhoneMasked, textAlign: TextAlign.center, style: theme.textTheme.titleLarge),
          const SizedBox(height: 4),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              const Icon(Icons.verified_rounded, size: 16, color: AppColors.income),
              const SizedBox(width: 4),
              Text('Mã hợp lệ, đã được máy chủ xác thực', style: theme.textTheme.bodySmall),
            ],
          ),
          if (v.amount != null) ...[
            const SizedBox(height: 16),
            Text(
              v.amount!.format(),
              textAlign: TextAlign.center,
              style: theme.textTheme.headlineMedium?.copyWith(color: scheme.primary),
            ),
          ],
          if (v.note != null) ...[
            const SizedBox(height: 4),
            Text('“${v.note}”', textAlign: TextAlign.center, style: theme.textTheme.bodyMedium),
          ],
          if (!v.receiverActive) ...[
            const SizedBox(height: 16),
            const ErrorBanner(message: 'Tài khoản người nhận hiện không nhận được tiền.'),
          ],
          const SizedBox(height: 22),
          PrimaryButton(
            label: 'Tiếp tục chuyển tiền',
            icon: Icons.arrow_forward_rounded,
            onPressed: v.receiverActive ? () => Navigator.of(context).pop(true) : null,
          ),
          const SizedBox(height: 8),
          TextButton(onPressed: () => Navigator.of(context).pop(false), child: const Text('Quét mã khác')),
        ],
      ),
    );
  }
}

class _CameraUnavailable extends StatelessWidget {
  const _CameraUnavailable({required this.onManual});
  final VoidCallback onManual;

  @override
  Widget build(BuildContext context) {
    return ColoredBox(
      color: const Color(0xFF111827),
      child: Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.no_photography_rounded, color: Colors.white70, size: 56),
              const SizedBox(height: 12),
              const Text(
                'Không mở được camera',
                style: TextStyle(color: Colors.white, fontSize: 18, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 6),
              const Text(
                'Hãy cấp quyền camera, hoặc nhập mã thủ công.',
                textAlign: TextAlign.center,
                style: TextStyle(color: Colors.white70),
              ),
              const SizedBox(height: 16),
              FilledButton.tonal(onPressed: onManual, child: const Text('Nhập mã thủ công')),
            ],
          ),
        ),
      ),
    );
  }
}

/// Dims the preview and draws 4 rounded corners around the scan area.
class _FramePainter extends CustomPainter {
  _FramePainter({required this.color});
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    final side = size.shortestSide * 0.68;
    final rect = Rect.fromCenter(center: size.center(Offset.zero).translate(0, -30), width: side, height: side);
    final hole = RRect.fromRectAndRadius(rect, const Radius.circular(28));
    canvas.drawPath(
      Path.combine(PathOperation.difference, Path()..addRect(Offset.zero & size), Path()..addRRect(hole)),
      Paint()..color = Colors.black.withValues(alpha: 0.45),
    );
    final stroke = Paint()
      ..color = color
      ..strokeWidth = 5
      ..style = PaintingStyle.stroke
      ..strokeCap = StrokeCap.round;
    const len = 34.0;
    const r = 28.0;
    for (final (cx, cy, sx, sy) in [
      (rect.left, rect.top, 1.0, 1.0),
      (rect.right, rect.top, -1.0, 1.0),
      (rect.left, rect.bottom, 1.0, -1.0),
      (rect.right, rect.bottom, -1.0, -1.0),
    ]) {
      final path = Path()
        ..moveTo(cx, cy + sy * (r + len))
        ..lineTo(cx, cy + sy * r)
        ..arcToPoint(Offset(cx + sx * r, cy), radius: const Radius.circular(r), clockwise: sx * sy > 0)
        ..lineTo(cx + sx * (r + len), cy);
      canvas.drawPath(path, stroke);
    }
  }

  @override
  bool shouldRepaint(_FramePainter old) => old.color != color;
}
