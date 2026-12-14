package com.prettygoodcomputing.m4

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.prettygoodcomputing.m4.core.player.FlipDetector
import com.prettygoodcomputing.m4.core.player.FlipListener

/**
 * Sensey's startFlipDetection and stopFlipDetection: the accelerometer's readings, at SENSOR_DELAY_NORMAL on the main
 * thread, go to K4's FlipDetector with the time each arrives. A phone without an accelerometer reads nothing.
 */
internal class FlipSensor(
    context: Context,
    listener: FlipListener,
    private val nanoTime: () -> Long = System::nanoTime,
) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val detector = FlipDetector(listener, nanoTime())

    fun start() {
        val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensors.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        sensors?.unregisterListener(this)
    }

    fun onReading(x: Float, y: Float, z: Float) = detector.onReading(x, y, z, nanoTime())

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        onReading(event.values[0], event.values[1], event.values[2])
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
