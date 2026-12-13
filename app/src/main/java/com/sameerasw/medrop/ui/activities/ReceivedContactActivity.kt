package com.sameerasw.medrop.ui.activities

import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.ui.sheets.ReceivedContactBottomSheet
import com.sameerasw.medrop.ui.theme.MeDropTheme
import com.sameerasw.medrop.utils.MeDropNfcManager
import com.sameerasw.medrop.viewmodels.MeDropViewModel

class ReceivedContactActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )

        setContent {
            val mainViewModel: MeDropViewModel = viewModel()
            val isPitchBlackThemeEnabled by mainViewModel.isPitchBlackThemeEnabled
            val context = LocalContext.current

            var bundleToDisplay by remember { mutableStateOf<ReceivedTransferBundle?>(null) }

            LaunchedEffect(Unit) {
                mainViewModel.check(context)
                val incoming = intent
                if (incoming?.action == NfcAdapter.ACTION_NDEF_DISCOVERED) {
                    val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        incoming.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        incoming.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
                    }
                    if (rawMsgs != null) {
                        for (raw in rawMsgs) {
                            val msg = raw as? NdefMessage ?: continue
                            val parsed = MeDropNfcManager.parseNdefMessage(msg)
                            if (parsed != null) {
                                bundleToDisplay = parsed
                                break
                            }
                        }
                    }
                }
                if (bundleToDisplay == null) {
                    finish()
                }
            }

            MeDropTheme(pitchBlackTheme = isPitchBlackThemeEnabled) {
                bundleToDisplay?.let { bundle ->
                    ReceivedContactBottomSheet(
                        bundle = bundle,
                        onSaved = { saved ->
                            mainViewModel.recordReceivedBundle(context, saved)
                        },
                        onDismissRequest = {
                            bundleToDisplay = null
                            finish()
                        },
                    )
                }
            }
        }
    }
}
