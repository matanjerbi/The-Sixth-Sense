package com.matan.sixthsense

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.GeomagneticField
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.matan.sixthsense.core.Astro
import com.matan.sixthsense.core.Look
import com.matan.sixthsense.core.Observer
import com.matan.sixthsense.core.Pass
import com.matan.sixthsense.core.Sgp4
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sqrt

enum class SatGroup(val key: String, val label: String) {
    STATIONS("stations", "תחנות חלל"), BRIGHT("visual", "בהירים"), GPS("gps-ops", "GPS"), STARLINK("starlink", "Starlink")
}

const val ISS = 25544
const val TIANGONG = 48274

object Orbits {
    private const val FRESH = 12 * 3600000L

    /** Orbits from the local copy, refreshed from CelesTrak at most twice a day. */
    fun load(ctx: Context, g: SatGroup): List<Sgp4> {
        val f = File(ctx.filesDir, g.key + ".csv")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > FRESH) try {
            val c = URL("https://celestrak.org/NORAD/elements/gp.php?GROUP=${g.key}&FORMAT=csv").openConnection() as HttpURLConnection
            c.connectTimeout = 12000; c.readTimeout = 40000
            c.setRequestProperty("User-Agent", "SixthSense/1.0 (personal Android app)")
            val t = c.inputStream.bufferedReader().use { it.readText() }
            if (t.startsWith("OBJECT_NAME")) f.writeText(t) else Log.w("SENSE", "orbits ${g.key}: ${t.take(80)}")
        } catch (e: Exception) { Log.w("SENSE", "orbits ${g.key}: $e") }
        val text = if (f.exists()) f.readText() else try {
            ctx.assets.open("orbits/${g.key}.csv").bufferedReader().use { it.readText() }
        } catch (e: Exception) { "" }
        val l = Sgp4.parseCsv(text)
        Log.i("SENSE", "orbits ${g.key}: ${l.size}")
        return l
    }

    fun title(s: Sgp4) = when (s.id) { ISS -> "תחנת החלל הבינלאומית"; TIANGONG -> "תחנת החלל הסינית"; else -> s.name }
}

/** A satellite above the horizon now, with its place one second later for smooth movement. */
class Dot(val sat: Sgp4, val group: SatGroup, val t: Long, val a: Look, val b: Look, val altKm: Double, val speed: Double, val lit: Boolean)

class SkyEngine(private val ctx: Context) {
    @Volatile var dots: List<Dot> = emptyList()
    @Volatile var groups: Set<SatGroup> = setOf(SatGroup.STATIONS, SatGroup.BRIGHT)
    @Volatile var loading = false
    @Volatile var failed = false
    @Volatile var observer: Observer? = null
    @Volatile var approximate = true
    @Volatile var declination = 0f
    @Volatile var selected = ISS
    @Volatile var track: List<Look> = emptyList()
    @Volatile var issPasses: List<Pass> = emptyList()
    @Volatile var issGround: Pair<Double, Double>? = null
    @Volatile var dark = false
    private val data = HashMap<SatGroup, List<Sgp4>>()
    @Volatile private var on = false
    private var trackFor = -1
    private var trackAt = 0L
    private var passesAt = 0L
    private var passesFor: Observer? = null

    fun start() {
        if (on) return
        on = true
        thread(name = "sky") {
            locate()
            var n = 0
            val below = HashMap<Int, Int>()
            while (on) {
                val t0 = System.currentTimeMillis()
                try { tick(t0, n++, below) } catch (e: Exception) { Log.e("SENSE", "sky", e) }
                Thread.sleep((1000 - (System.currentTimeMillis() - t0)).coerceIn(50, 1000))
            }
        }
    }

    fun stop() { on = false }

    private fun tick(t: Long, n: Int, below: HashMap<Int, Int>) {
        for (g in groups) if (g !in data) {
            loading = true
            data[g] = Orbits.load(ctx, g)
            loading = false
        }
        if (n % 30 == 29) locate()
        val o = observer ?: return
        val stations = data[SatGroup.STATIONS] ?: Orbits.load(ctx, SatGroup.STATIONS).also { data[SatGroup.STATIONS] = it }
        failed = groups.all { data[it].isNullOrEmpty() }
        val now = System.currentTimeMillis()
        dark = Astro.sunElevation(o, now.toDouble()) < -4
        val sun = Astro.sun(now.toDouble())
        val r = DoubleArray(3); val q = DoubleArray(3)
        val out = ArrayList<Dot>()
        val seen = HashSet<Int>()
        for (g in SatGroup.values()) if (g in groups) for (s in data[g].orEmpty()) {
            if (!seen.add(s.id) || (below[s.id] ?: 0) > n) continue
            if (!s.position(now.toDouble(), r)) continue
            val a = Astro.look(o, r, now.toDouble())
            // Far below the horizon: no need to look again for a few seconds
            if (a.el < -12) { below[s.id] = n + 8; continue }
            if (a.el < 0) continue
            s.position(now + 1000.0, q)
            val b = Astro.look(o, q, now + 1000.0)
            val v = sqrt((q[0] - r[0]) * (q[0] - r[0]) + (q[1] - r[1]) * (q[1] - r[1]) + (q[2] - r[2]) * (q[2] - r[2]))
            val alt = sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2]) - 6371
            out.add(Dot(s, g, now, a, b, alt, v, Astro.sunlit(r, sun)))
        }
        dots = out
        stations.firstOrNull { it.id == ISS }?.let { iss ->
            if (iss.position(now.toDouble(), r)) issGround = Astro.ground(r, now.toDouble())
            if (passesFor !== o || now - passesAt > 600000 || issPasses.firstOrNull()?.let { it.endMs < now } == true) {
                issPasses = Astro.passes(iss, o, now, 72); passesAt = now; passesFor = o
            }
        }
        if (trackFor != selected || now - trackAt > 20000) {
            val s = data.values.asSequence().flatten().firstOrNull { it.id == selected }
            val l = ArrayList<Look>()
            if (s != null) for (k in -40..60) {
                val tt = now + k * 10000.0
                if (s.position(tt, r)) l.add(Astro.look(o, r, tt))
            }
            track = l; trackFor = selected; trackAt = now
        }
    }

    @SuppressLint("MissingPermission")
    private fun locate() {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var best: Location? = null
        try {
            for (p in lm.getProviders(true)) lm.getLastKnownLocation(p)?.let { if (best == null || it.time > best!!.time) best = it }
            if (best == null || System.currentTimeMillis() - best!!.time > 600000)
                for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) if (lm.isProviderEnabled(p))
                    lm.getCurrentLocation(p, null, ctx.mainExecutor) { l -> if (l != null) use(l) }
        } catch (e: SecurityException) { Log.w("SENSE", "no location permission") }
        val b = best
        if (b != null) use(b) else if (observer == null) {
            val sp = Alerts.prefs(ctx)
            observer = Observer(sp.getFloat("lat", 32.08f).toDouble(), sp.getFloat("lon", 34.83f).toDouble(), 30.0)
            declination = 5f
        }
    }

    private fun use(l: Location) {
        val o = observer
        if (!approximate && o != null && Math.abs(o.latDeg - l.latitude) < 0.01 && Math.abs(o.lonDeg - l.longitude) < 0.01) return
        observer = Observer(l.latitude, l.longitude, l.altitude)
        approximate = false
        declination = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), System.currentTimeMillis()).declination
        Alerts.prefs(ctx).edit().putFloat("lat", l.latitude.toFloat()).putFloat("lon", l.longitude.toFloat()).apply()
    }
}

fun compassName(az: Double) = listOf("צפון", "צפון־מזרח", "מזרח", "דרום־מזרח", "דרום", "דרום־מערב", "מערב", "צפון־מערב")[(((az + 22.5) % 360) / 45).toInt()]
fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))

/** Alerts five minutes before the space station can be seen by eye. */
object Alerts {
    const val LEAD = 5 * 60000L
    fun prefs(c: Context) = c.getSharedPreferences("sense", Context.MODE_PRIVATE)!!
    fun enabled(c: Context) = prefs(c).getBoolean("alerts", false)

    fun set(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("alerts", on).apply()
        if (on) thread { schedule(c) } else (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(intent(c, 0, 0, 0))
    }

    private fun intent(c: Context, start: Long, az: Int, el: Int): PendingIntent = PendingIntent.getBroadcast(c, 1,
        Intent(c, PassReceiver::class.java).setAction("com.matan.sixthsense.PASS").putExtra("start", start).putExtra("az", az).putExtra("el", el),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Runs off the main thread: may fetch fresh orbits. */
    fun schedule(c: Context) {
        val sp = prefs(c)
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        val iss = Orbits.load(c, SatGroup.STATIONS).firstOrNull { it.id == ISS }
        val o = Observer(sp.getFloat("lat", 32.08f).toDouble(), sp.getFloat("lon", 34.83f).toDouble(), 30.0)
        val p = iss?.let { s -> Astro.passes(s, o, now, 72).firstOrNull { it.visible && it.maxEl >= 15 && it.startMs - LEAD > now + 1000 } }
        // The orbit changes a little every day, so recheck at least daily until the pass is near
        if (p != null && p.startMs - now < 24 * 3600000L) set(am, p.startMs - LEAD, intent(c, p.startMs, p.startAz.toInt(), p.maxEl.toInt()))
        else set(am, now + 20 * 3600000L, intent(c, 0, 0, 0))
        Log.i("SENSE", "alert: ${p?.let { Date(it.startMs) }}")
    }

    private fun set(am: AlarmManager, at: Long, pi: PendingIntent) = try {
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    } catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
}

class PassReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (!Alerts.enabled(c)) return
        val start = i.getLongExtra("start", 0)
        if (start > System.currentTimeMillis() - 60000) {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel("pass", "מעבר תחנת החלל", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java).putExtra("mode", 4),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            try {
                nm.notify(7, NotificationCompat.Builder(c, "pass").setSmallIcon(R.drawable.ic_note)
                    .setContentTitle("תחנת החלל עוברת מעליך ב־${clock(start)}")
                    .setContentText("צא החוצה והסתכל ל${compassName(i.getIntExtra("az", 0).toDouble())}. היא תגיע לגובה ${i.getIntExtra("el", 0)}°.")
                    .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open).build())
            } catch (e: SecurityException) { Log.w("SENSE", "no notification permission") }
        }
        val r = goAsync()
        thread { try { Alerts.schedule(c) } finally { r.finish() } }
    }
}
