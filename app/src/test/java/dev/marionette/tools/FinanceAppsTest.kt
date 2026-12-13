package dev.marionette.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class FinanceAppsTest {
    @Test
    fun detectsPaymentAndBankApps() {
        listOf(
            "Yape" to "com.bcp.innovacxion.yapeapp", "Plin" to "pe.interbank.plin", "Nequi" to "com.nequi.MobileApp",
            "Mercado Pago" to "com.mercadopago.wallet", "Google Wallet" to "com.google.android.apps.walletnfcrel",
            "OTP Bank" to "hu.otpbank.mobile", "Raiffeisen" to "cz.rb.mobilebanking", "M-PESA" to "com.safaricom.mpesa.lifestyle",
        ).forEach { (label, pkg) -> assertEquals(label, true, FinanceApps.isFinance(label, pkg)) }
    }

    @Test
    fun leavesOtherAppsAlone() {
        listOf(
            "Play Store" to "com.android.vending", "WhatsApp" to "com.whatsapp", "Spotify" to "com.spotify.music",
            "Maps" to "com.google.android.apps.maps", "Messages" to "com.google.android.apps.messaging", "Clock" to "com.google.android.deskclock",
            "Viber" to "com.viber.voip", "Display" to "com.example.display",
        ).forEach { (label, pkg) -> assertEquals(label, false, FinanceApps.isFinance(label, pkg)) }
    }
}
