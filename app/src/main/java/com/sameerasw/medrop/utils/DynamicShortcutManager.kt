package com.sameerasw.medrop.utils

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.MainActivity

object DynamicShortcutManager {

    private const val SHORTCUT_ID_PREFIX = "shortcut_mode_"

    fun updateShortcuts(context: Context, settings: EssentialShareSettings?) {
        val safe = settings ?: EssentialShareSettings()
        val shortcuts = mutableListOf<ShortcutInfoCompat>()

        val modes = mutableListOf(
            Triple(
                ShareModeType.SEND,
                context.getString(R.string.feat_share_tab_send),
                R.drawable.rounded_upload_24,
            )
        )
        if (safe.receiveTabEnabled) {
            modes.add(
                Triple(
                    ShareModeType.RECEIVE,
                    context.getString(R.string.feat_share_tab_receive),
                    R.drawable.rounded_download_24,
                )
            )
        }

        modes.forEachIndexed { rank, (mode, label, iconRes) ->
            val intent = Intent(context, MainActivity::class.java).apply {
                action = "com.sameerasw.medrop.action.SHARE"
                putExtra("extra_share_mode", mode.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }

            val shortcut = ShortcutInfoCompat.Builder(context, "$SHORTCUT_ID_PREFIX${mode.name.lowercase()}")
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(IconCompat.createWithResource(context, iconRes))
                .setIntent(intent)
                .setRank(rank)
                .build()

            shortcuts.add(shortcut)
        }

        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }
}
