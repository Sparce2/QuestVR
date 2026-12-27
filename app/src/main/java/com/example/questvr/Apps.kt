package com.example.questvr

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas

class AppEntry(val id: String, val name: String, val icon: Bitmap, val game: Boolean)

/** Apps instalados que têm ícone na tela inicial do celular. */
object Apps {
    @Suppress("DEPRECATION")
    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(query, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                val info = it.activityInfo
                val icon = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                val drawable = it.loadIcon(pm)
                drawable.setBounds(0, 0, 128, 128)
                drawable.draw(Canvas(icon))
                val game = info.applicationInfo.category == ApplicationInfo.CATEGORY_GAME ||
                    info.applicationInfo.flags and ApplicationInfo.FLAG_IS_GAME != 0
                AppEntry(ComponentName(info.packageName, info.name).flattenToString(),
                    it.loadLabel(pm).toString(), icon, game)
            }
            .sortedBy { it.name.lowercase() }
    }

    /** O app abre em tela normal, fora do VR. */
    fun launch(context: Context, id: String) {
        val component = ComponentName.unflattenFromString(id) ?: return
        try {
            context.startActivity(Intent.makeMainActivity(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // desinstalado ou bloqueado pelo sistema
        }
    }
}
