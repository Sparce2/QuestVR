package com.example.questvr

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

class AppEntry(val id: String, val name: String, val icon: Bitmap, val game: Boolean)

/** Apps instalados que têm ícone na tela inicial do celular. */
object Apps {
    /** Serviços com versão web, que dá para mostrar dentro do VR. */
    private class Site(val name: String, val url: String, val color: Int, val packages: List<String>)

    private val SITES = listOf(
        Site("Instagram", "https://www.instagram.com/", 0xFFD6336C.toInt(),
            listOf("com.instagram.android", "com.instagram.lite")),
        Site("YouTube", "https://m.youtube.com/", 0xFFE03131.toInt(), listOf("com.google.android.youtube")),
        Site("TikTok", "https://www.tiktok.com/", 0xFF212529.toInt(),
            listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")),
        Site("Facebook", "https://m.facebook.com/", 0xFF1C7ED6.toInt(),
            listOf("com.facebook.katana", "com.facebook.lite")),
        Site("Twitch", "https://m.twitch.tv/", 0xFF7048E8.toInt(), listOf("tv.twitch.android.app")),
        Site("X", "https://x.com/", 0xFF343A40.toInt(), listOf("com.twitter.android")),
        Site("Reddit", "https://www.reddit.com/", 0xFFF76707.toInt(), listOf("com.reddit.frontpage")),
        Site("Pinterest", "https://www.pinterest.com/", 0xFFC92A2A.toInt(), listOf("com.pinterest")),
        Site("Telegram", "https://web.telegram.org/", 0xFF228BE6.toInt(), listOf("org.telegram.messenger")),
        Site("Discord", "https://discord.com/app", 0xFF5865F2.toInt(), listOf("com.discord")),
        Site("Spotify", "https://open.spotify.com/", 0xFF1DB954.toInt(), listOf("com.spotify.music")),
        Site("Gmail", "https://mail.google.com/", 0xFFEA4335.toInt(), listOf("com.google.android.gm")),
        Site("Maps", "https://www.google.com/maps", 0xFF34A853.toInt(), listOf("com.google.android.apps.maps")),
        Site("Kwai", "https://www.kwai.com/", 0xFFFD7E14.toInt(), listOf("com.kwai.video"))
    )

    /** Endereço web de um app instalado, se ele tiver um. */
    fun webFor(id: String): String? {
        if (id.startsWith("web:")) return id.removePrefix("web:")
        val pkg = id.substringBefore('/')
        return SITES.firstOrNull { pkg in it.packages }?.url
    }

    /** Atalhos do cinema, com o ícone do app instalado quando houver. */
    fun cinema(installed: List<AppEntry>): List<AppEntry> = SITES.map { site ->
        val app = installed.firstOrNull { it.id.substringBefore('/') in site.packages }
        AppEntry("web:${site.url}", site.name, app?.icon ?: letter(site.name, site.color), false)
    }

    private fun letter(name: String, color: Int): Bitmap {
        val icon = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val c = Canvas(icon)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        c.drawRoundRect(0f, 0f, 128f, 128f, 34f, 34f, p)
        p.color = Color.WHITE
        p.textSize = 76f
        p.textAlign = Paint.Align.CENTER
        p.isFakeBoldText = true
        c.drawText(name.take(1), 64f, 92f, p)
        return icon
    }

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
