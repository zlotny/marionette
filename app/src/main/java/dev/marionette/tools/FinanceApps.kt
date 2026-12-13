package dev.marionette.tools

import android.content.pm.PackageManager

object FinanceApps {
    private val PACKAGE_PARTS = listOf("bank", "banco", "banca", "banque", "wallet", "pay", "finance", "crypto", "authenticator", "yape", "nequi", "daviplata", "mpesa", "bizum", "venmo", "zelle", "binance", "coinbase")
    private val LABEL_WORDS = setOf(
        "bank", "banco", "banca", "banque", "wallet", "pay", "pago", "pagos", "finance", "finanzas", "authenticator", "yape", "plin", "nequi",
        "daviplata", "mpesa", "bizum", "venmo", "zelle", "paytm", "phonepe", "bhim", "upi", "revolut", "wise", "binance", "coinbase", "otp", "token",
    )

    fun isFinance(label: String, packageName: String): Boolean {
        val parts = packageName.lowercase().split('.', '_')
        if (parts.drop(1).any { part -> PACKAGE_PARTS.any { it in part } }) return true
        return InstalledApps.fold(label).split(' ').any { it in LABEL_WORDS }
    }

    fun packages(pm: PackageManager): Set<String> =
        InstalledApps.list(pm).filter { isFinance(it.label, it.packageName) }.mapTo(mutableSetOf()) { it.packageName }
}
