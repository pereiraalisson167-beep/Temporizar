package br.com.temporizar.app.system

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import br.com.temporizar.app.domain.Clock
import br.com.temporizar.app.domain.ClockSource

/** Relógios reais do aparelho: tempo desde o boot, relógio de parede e número do boot. */
class AndroidClock(context: Context) : ClockSource {
    private val resolver = context.applicationContext.contentResolver

    override fun now(): Clock = Clock(
        elapsed = SystemClock.elapsedRealtime(),
        wall = System.currentTimeMillis(),
        bootCount = runCatching { Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0) }.getOrDefault(0)
    )
}
