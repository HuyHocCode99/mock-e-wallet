import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/format.dart';
import '../../../data/api/api_error.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';
import 'auth_layout.dart';

class RegisterScreen extends ConsumerStatefulWidget {
  const RegisterScreen({super.key});

  @override
  ConsumerState<RegisterScreen> createState() => _RegisterScreenState();
}

class _RegisterScreenState extends ConsumerState<RegisterScreen> {
  final _form = GlobalKey<FormState>();
  final _name = TextEditingController();
  final _phone = TextEditingController();
  final _email = TextEditingController();
  final _password = TextEditingController();
  final _confirm = TextEditingController();
  bool _obscure = true;
  bool _loading = false;
  ApiError? _error;

  static final _letterAndDigit = RegExp(r'^(?=.*[A-Za-z])(?=.*\d).+$');
  static final _emailPattern = RegExp(r'^[^@\s]+@[^@\s]+\.[^@\s]+$');

  @override
  void dispose() {
    for (final c in [_name, _phone, _email, _password, _confirm]) {
      c.dispose();
    }
    super.dispose();
  }

  String? _serverError(String field) => _error?.fieldErrors[field];

  Future<void> _submit() async {
    setState(() => _error = null);
    if (!_form.currentState!.validate()) return;
    setState(() => _loading = true);
    try {
      await ref
          .read(authControllerProvider.notifier)
          .register(
            phone: normalizePhone(_phone.text),
            password: _password.text,
            fullName: _name.text.trim(),
            email: _email.text.trim().isEmpty ? null : _email.text.trim(),
          );
      // Signed in with needsPin = true: the router opens "set PIN".
    } on ApiError catch (e) {
      if (mounted) setState(() => _error = e);
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    return AuthLayout(
      title: 'Tạo ví mới',
      subtitle: 'Chỉ mất một phút, ví VND được tạo ngay',
      child: Form(
        key: _form,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            TextFormField(
              controller: _name,
              textCapitalization: TextCapitalization.words,
              decoration: InputDecoration(
                labelText: 'Họ và tên',
                prefixIcon: const Icon(Icons.person_rounded),
                errorText: _serverError('fullName'),
              ),
              validator: (v) =>
                  (v ?? '').trim().isEmpty ? 'Nhập họ tên' : ((v ?? '').length > 150 ? 'Tối đa 150 ký tự' : null),
            ),
            const SizedBox(height: 14),
            TextFormField(
              controller: _phone,
              keyboardType: TextInputType.phone,
              decoration: InputDecoration(
                labelText: 'Số điện thoại',
                prefixIcon: const Icon(Icons.phone_iphone_rounded),
                errorText: _serverError('phone'),
              ),
              validator: (v) =>
                  vnPhone.hasMatch((v ?? '').replaceAll(' ', '')) ? null : 'Ví dụ 0912345678 hoặc +84912345678',
            ),
            const SizedBox(height: 14),
            TextFormField(
              controller: _email,
              keyboardType: TextInputType.emailAddress,
              decoration: InputDecoration(
                labelText: 'Email (không bắt buộc)',
                prefixIcon: const Icon(Icons.alternate_email_rounded),
                errorText: _serverError('email'),
              ),
              validator: (v) =>
                  (v ?? '').trim().isEmpty || _emailPattern.hasMatch(v!.trim()) ? null : 'Email không hợp lệ',
            ),
            const SizedBox(height: 14),
            TextFormField(
              controller: _password,
              obscureText: _obscure,
              decoration: InputDecoration(
                labelText: 'Mật khẩu',
                helperText: 'Ít nhất 8 ký tự, gồm cả chữ và số',
                prefixIcon: const Icon(Icons.lock_rounded),
                errorText: _serverError('password'),
                suffixIcon: IconButton(
                  icon: Icon(_obscure ? Icons.visibility_rounded : Icons.visibility_off_rounded),
                  onPressed: () => setState(() => _obscure = !_obscure),
                ),
              ),
              validator: (v) {
                final s = v ?? '';
                if (s.length < 8 || s.length > 72) return 'Từ 8 đến 72 ký tự';
                return _letterAndDigit.hasMatch(s) ? null : 'Cần có cả chữ và số';
              },
            ),
            const SizedBox(height: 14),
            TextFormField(
              controller: _confirm,
              obscureText: _obscure,
              decoration: const InputDecoration(
                labelText: 'Nhập lại mật khẩu',
                prefixIcon: Icon(Icons.lock_outline_rounded),
              ),
              validator: (v) => v == _password.text ? null : 'Mật khẩu nhập lại không khớp',
            ),
            const SizedBox(height: 20),
            if (_error != null) ...[ErrorBanner(message: _error!.message), const SizedBox(height: 16)],
            PrimaryButton(
              label: 'Đăng ký',
              loading: _loading,
              onPressed: _submit,
              icon: Icons.person_add_alt_1_rounded,
            ),
            const SizedBox(height: 12),
            TextButton(
              onPressed: _loading ? null : () => context.go('/login'),
              child: const Text('Đã có tài khoản? Đăng nhập'),
            ),
          ],
        ),
      ),
    );
  }
}
