package com.matan.sixthsense.core

import kotlin.math.*

/** SGP4 orbit propagator (WGS-72). High orbits use the secular part only, good to a fraction of a degree. */
class Sgp4(
    val name: String, val id: Int, val epochMs: Double,
    noRevDay: Double, private val ecco: Double, incDeg: Double, nodeDeg: Double, argpDeg: Double, mDeg: Double,
    private val bstar: Double,
) {
    private val inclo = Math.toRadians(incDeg)
    private val nodeo = Math.toRadians(nodeDeg)
    private val argpo = Math.toRadians(argpDeg)
    private val mo = Math.toRadians(mDeg)
    private val cosio = cos(inclo)
    private val sinio = sin(inclo)
    private val no: Double
    private val con41: Double
    private val x1mth2: Double
    private val x7thm1: Double
    private val simple: Boolean
    private val eta: Double
    private val cc1: Double
    private val cc4: Double
    private val cc5: Double
    private val mdot: Double
    private val argpdot: Double
    private val nodedot: Double
    private val omgcof: Double
    private val xmcof: Double
    private val nodecf: Double
    private val t2cof: Double
    private var t3cof = 0.0
    private var t4cof = 0.0
    private var t5cof = 0.0
    private var d2 = 0.0
    private var d3 = 0.0
    private var d4 = 0.0
    private val xlcof: Double
    private val aycof: Double
    private val delmo: Double
    private val sinmao: Double
    private val a0: Double

    init {
        val c2 = cosio * cosio
        val eosq = ecco * ecco
        val omeosq = 1 - eosq
        val rteosq = sqrt(omeosq)
        val noK = noRevDay * 2 * PI / 1440
        val ak = (KE / noK).pow(X2O3)
        val dd = 0.75 * J2 * (3 * c2 - 1) / (rteosq * omeosq)
        var del = dd / (ak * ak)
        val adel = ak * (1 - del * del - del * (1.0 / 3 + 134 * del * del / 81))
        del = dd / (adel * adel)
        no = noK / (1 + del)
        val ao = (KE / no).pow(X2O3)
        a0 = ao
        val po = ao * omeosq
        val con42 = 1 - 5 * c2
        con41 = -con42 - c2 - c2
        val posq = po * po
        val rp = ao * (1 - ecco)
        val deep = 2 * PI / no >= 225
        simple = deep || rp < 220 / RE + 1
        var s4 = 78 / RE + 1
        var qz = ((120 - 78) / RE).pow(4)
        val perige = (rp - 1) * RE
        if (perige < 156) {
            s4 = if (perige < 98) 20.0 else perige - 78
            qz = ((120 - s4) / RE).pow(4)
            s4 = s4 / RE + 1
        }
        val pinvsq = 1 / posq
        val tsi = 1 / (ao - s4)
        eta = ao * ecco * tsi
        val etasq = eta * eta
        val eeta = ecco * eta
        val psisq = abs(1 - etasq)
        val coef = qz * tsi.pow(4)
        val coef1 = coef / psisq.pow(3.5)
        val cc2 = coef1 * no * (ao * (1 + 1.5 * etasq + eeta * (4 + etasq)) +
            0.375 * J2 * tsi / psisq * con41 * (8 + 3 * etasq * (8 + etasq)))
        cc1 = bstar * cc2
        val cc3 = if (ecco > 1e-4) -2 * coef * tsi * J3OJ2 * no * sinio / ecco else 0.0
        x1mth2 = 1 - c2
        cc4 = 2 * no * coef1 * ao * omeosq * (eta * (2 + 0.5 * etasq) + ecco * (0.5 + 2 * etasq) -
            J2 * tsi / (ao * psisq) * (-3 * con41 * (1 - 2 * eeta + etasq * (1.5 - 0.5 * eeta)) +
            0.75 * x1mth2 * (2 * etasq - eeta * (1 + etasq)) * cos(2 * argpo)))
        cc5 = 2 * coef1 * ao * omeosq * (1 + 2.75 * (etasq + eeta) + eeta * etasq)
        val c4 = c2 * c2
        val t1 = 1.5 * J2 * pinvsq * no
        val t2 = 0.5 * t1 * J2 * pinvsq
        val t3 = -0.46875 * J4 * pinvsq * pinvsq * no
        mdot = no + 0.5 * t1 * rteosq * con41 + 0.0625 * t2 * rteosq * (13 - 78 * c2 + 137 * c4)
        argpdot = -0.5 * t1 * con42 + 0.0625 * t2 * (7 - 114 * c2 + 395 * c4) + t3 * (3 - 36 * c2 + 49 * c4)
        val xhdot1 = -t1 * cosio
        nodedot = xhdot1 + (0.5 * t2 * (4 - 19 * c2) + 2 * t3 * (3 - 7 * c2)) * cosio
        omgcof = bstar * cc3 * cos(argpo)
        xmcof = if (ecco > 1e-4) -X2O3 * coef * bstar / eeta else 0.0
        nodecf = 3.5 * omeosq * xhdot1 * cc1
        t2cof = 1.5 * cc1
        xlcof = -0.25 * J3OJ2 * sinio * (3 + 5 * cosio) / max(1 + cosio, 1.5e-12)
        aycof = -0.5 * J3OJ2 * sinio
        delmo = (1 + eta * cos(mo)).pow(3)
        sinmao = sin(mo)
        x7thm1 = 7 * c2 - 1
        if (!simple) {
            val cs = cc1 * cc1
            d2 = 4 * ao * tsi * cs
            val temp = d2 * tsi * cc1 / 3
            d3 = (17 * ao + s4) * temp
            d4 = 0.5 * temp * ao * tsi * (221 * ao + 31 * s4) * cc1
            t3cof = d2 + 2 * cs
            t4cof = 0.25 * (3 * d3 + cc1 * (12 * d2 + 10 * cs))
            t5cof = 0.2 * (3 * d4 + 12 * cc1 * d3 + 6 * d2 * d2 + 15 * cs * (2 * d2 + cs))
        }
    }

    /** Position in km, inertial (TEME) frame. Returns false if the orbit has decayed. */
    fun position(timeMs: Double, out: DoubleArray): Boolean {
        val t = (timeMs - epochMs) / 60000.0
        val xmdf = mo + mdot * t
        val argpdf = argpo + argpdot * t
        var argp = argpdf
        var mm = xmdf
        val t2 = t * t
        val node = nodeo + nodedot * t + nodecf * t2
        var ta = 1 - cc1 * t
        var te = bstar * cc4 * t
        var tl = t2cof * t2
        if (!simple) {
            val dm = 1 + eta * cos(xmdf)
            val temp = omgcof * t + xmcof * (dm * dm * dm - delmo)
            mm = xmdf + temp
            argp = argpdf - temp
            val t3 = t2 * t
            val t4 = t3 * t
            ta = ta - d2 * t2 - d3 * t3 - d4 * t4
            te += bstar * cc5 * (sin(mm) - sinmao)
            tl += t3cof * t3 + t4 * (t4cof + t * t5cof)
        }
        val am = a0 * ta * ta
        val em = max(ecco - te, 1e-6)
        if (em >= 1 || am < 0.95) return false
        mm += no * tl
        val axnl = em * cos(argp)
        var temp = 1 / (am * (1 - em * em))
        val aynl = em * sin(argp) + temp * aycof
        val u = (mm + argp + temp * xlcof * axnl) % (2 * PI)
        var eo = u
        var se = 0.0
        var ce = 0.0
        var step = 9.0
        var k = 0
        while (abs(step) >= 1e-12 && k++ < 10) {
            se = sin(eo); ce = cos(eo)
            step = (u - aynl * ce + axnl * se - eo) / (1 - ce * axnl - se * aynl)
            step = step.coerceIn(-0.95, 0.95)
            eo += step
        }
        val ecose = axnl * ce + aynl * se
        val esine = axnl * se - aynl * ce
        val el2 = axnl * axnl + aynl * aynl
        val pl = am * (1 - el2)
        if (pl < 0) return false
        val rl = am * (1 - ecose)
        val betal = sqrt(1 - el2)
        temp = esine / (1 + betal)
        val sinu = am / rl * (se - aynl - axnl * temp)
        val cosu = am / rl * (ce - axnl + aynl * temp)
        var su = atan2(sinu, cosu)
        val sin2u = 2 * cosu * sinu
        val cos2u = 1 - 2 * sinu * sinu
        val t1 = 0.5 * J2 / pl
        val tt = t1 / pl
        val mrt = rl * (1 - 1.5 * tt * betal * con41) + 0.5 * t1 * x1mth2 * cos2u
        if (mrt < 1) return false
        su -= 0.25 * tt * x7thm1 * sin2u
        val xnode = node + 1.5 * tt * cosio * sin2u
        val xinc = inclo + 1.5 * tt * cosio * sinio * cos2u
        val ss = sin(su); val cs = cos(su)
        val sn = sin(xnode); val cn = cos(xnode)
        val si = sin(xinc); val ci = cos(xinc)
        out[0] = mrt * RE * (-sn * ci * ss + cn * cs)
        out[1] = mrt * RE * (cn * ci * ss + sn * cs)
        out[2] = mrt * RE * si * ss
        return true
    }

    companion object {
        const val RE = 6378.135
        const val KE = 0.07436691613317342
        const val J2 = 0.001082616
        const val J4 = -0.00000165597
        const val J3OJ2 = -0.00000253881 / J2
        const val X2O3 = 2.0 / 3

        /** Parses CelesTrak's CSV (OMM) format, which also covers catalog numbers too big for old TLEs. */
        fun parseCsv(text: String): List<Sgp4> {
            val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
            if (lines.size < 2) return emptyList()
            val h = lines[0].trim().split(',')
            fun ix(n: String) = h.indexOf(n)
            val iName = ix("OBJECT_NAME"); val iId = ix("NORAD_CAT_ID"); val iEp = ix("EPOCH")
            val iN = ix("MEAN_MOTION"); val iE = ix("ECCENTRICITY"); val iI = ix("INCLINATION")
            val iR = ix("RA_OF_ASC_NODE"); val iW = ix("ARG_OF_PERICENTER"); val iM = ix("MEAN_ANOMALY"); val iB = ix("BSTAR")
            if (listOf(iName, iId, iEp, iN, iE, iI, iR, iW, iM, iB).any { it < 0 }) return emptyList()
            return lines.drop(1).mapNotNull { l ->
                try {
                    val f = l.trim().split(',')
                    val ep = java.time.LocalDateTime.parse(f[iEp].removeSuffix("Z")).toInstant(java.time.ZoneOffset.UTC)
                    Sgp4(f[iName].trim('"', ' '), f[iId].toInt(), ep.epochSecond * 1000.0 + ep.nano / 1e6,
                        f[iN].toDouble(), f[iE].toDouble(), f[iI].toDouble(), f[iR].toDouble(), f[iW].toDouble(),
                        f[iM].toDouble(), f[iB].toDouble())
                } catch (e: Exception) { null }
            }
        }
    }
}
