package com.mockwallet.auth.dto;

import com.mockwallet.wallet.dto.WalletView;

/** wallet is null for accounts without a VND wallet. pinSet tells support whether a PIN exists, not the PIN. */
public record AdminUserDetail(AdminUserView user, boolean pinSet, WalletView wallet) {
}
