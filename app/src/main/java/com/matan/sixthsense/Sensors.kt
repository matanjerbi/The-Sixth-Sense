package com.matan.sixthsense

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/** Live readings from the phone's motion and magnetic sensors. */
class Sensors(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    /** Device to world (east, magnetic north, up), row-major 3x3. */
    @Volatile var rotation: FloatArray? = null
        private set
    /** Raw magnetic field in device axes, microtesla, minus the phone's own bias. */
    @Volatile var magnetic: FloatArray? = null
        private set
    @Volatile var shake = 0f
        private set
    @Volatile var compassAccuracy = 3
        private set
    private var bias: FloatArray? = null

    val hasMagnet = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null

    fun start() {
        for (t in intArrayOf(Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED, Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_GYROSCOPE))
            sm.getDefaultSensor(t)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm.unregisterListener(this)

    /** Freeze the phone's own bias, so that a nearby magnet can't be "calibrated away". */
    fun lockBias() { bias = null }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                val m = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(m, e.values)
                rotation = m
            }
            Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED -> {
                val b = bias ?: floatArrayOf(e.values[3], e.values[4], e.values[5]).also { bias = it }
                magnetic = floatArrayOf(e.values[0] - b[0], e.values[1] - b[1], e.values[2] - b[2])
                hasRaw = true
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                compassAccuracy = e.accuracy
                if (!hasRaw) magnetic = e.values.copyOf(3)
            }
            Sensor.TYPE_GYROSCOPE -> {
                val v = e.values
                val s = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
                shake += 0.15f * (s - shake)
            }
        }
    }

    private var hasRaw = false
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
