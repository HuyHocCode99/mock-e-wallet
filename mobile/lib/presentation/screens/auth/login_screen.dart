import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/format.dart';
import '../../../data/api/api_error.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';
import 'auth_layout.dart';

class LoginScreen extends ConsumerStatefulWidget {
  const LoginScreen({super.key});

  @override
  ConsumerState<LoginScreen> createState() => _LoginScreenState();
}

class _LoginScreenState extends ConsumerState<LoginScreen> {
  final _form = GlobalKey<FormState>();
  final _phone = TextEditingController();
  final _password = TextEditingController();
  bool _obscure = true;
  bool _loading = false;
  ApiError? _error;

  @override
  void dispose() {
    _phone.dispose();
    _password.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    if (!_form.currentState!.validate()) return;
    setState(() {
      _loading = true;
      _error = null;
    });
    try {
      await ref.read(authControllerProvider.notifier).login(normalizePhone(_phone.text), _password.text);
      // No navigation here: the router's redirect reacts to the new auth state.
    } on ApiError catch (e) {
      if (mounted) setState(() => _error = e);
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final auth = ref.watch(authControllerProvider);
    final expired = auth is SignedOut && auth.sessionExpired;
    return AuthLayout(
      title: 'Chào mừng trở lại',
      subtitle: 'Đăng nhập để quản lý ví của bạn',
      child: Form(
        key: _form,
        child: AutofillGroup(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (expired && _error == null) ...[
                const ErrorBanner(message: 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.'),
                const SizedBox(height: 16),
              ],
              TextFormField(
                controller: _phone,
                keyboardType: TextInputType.phone,
                autofillHints: const [AutofillHints.telephoneNumber],
                textInputAction: TextInputAction.next,
                decoration: const InputDecoration(
                  labelText: 'Số điện thoại',
                  prefixIcon: Icon(Icons.phone_iphone_rounded),
                ),
                validator: (v) =>
                    vnPhone.hasMatch((v ?? '').replaceAll(' ', '')) ? null : 'Số điện thoại Việt Nam không hợp lệ',
              ),
              const SizedBox(height: 14),
              TextFormField(
                controller: _password,
                obscureText: _obscure,
                autofillHints: const [AutofillHints.password],
                onFieldSubmitted: (_) => _submit(),
                decoration: InputDecoration(
                  labelText: 'Mật khẩu',
                  prefixIcon: const Icon(Icons.lock_rounded),
                  suffixIcon: IconButton(
                    tooltip: _obscure ? 'Hiện mật khẩu' : 'Ẩn mật khẩu',
                    icon: Icon(_obscure ? Icons.visibility_rounded : Icons.visibility_off_rounded),
                    onPressed: () => setState(() => _obscure = !_obscure),
                  ),
                ),
                validator: (v) => (v ?? '').isEmpty ? 'Nhập mật khẩu' : null,
              ),
              const SizedBox(height: 20),
              if (_error != null) ...[ErrorBanner(message: _error!.message), const SizedBox(height: 16)],
              PrimaryButton(label: 'Đăng nhập', loading: _loading, onPressed: _submit, icon: Icons.login_rounded),
              const SizedBox(height: 12),
              TextButton(
                onPressed: _loading ? null : () => context.go('/register'),
                child: const Text('Chưa có tài khoản? Đăng ký ngay'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
