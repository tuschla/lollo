package app.milestone

import android.os.SystemClock
import java.time.ZoneId
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toKotlinTimeZone

internal actual fun wallClockMillis(): Long = System.currentTimeMillis()

internal actual fun deviceMonotonicMillis(): Long = SystemClock.elapsedRealtime()

// Not TimeZoneContext.System.currentTimeZone(): it looks the id up as it is and throws for
// one the platform knows and java.time only by its short-id table ("EST").
internal actual fun deviceTimeZone(): TimeZone = ZoneId.systemDefault().toKotlinTimeZone()
