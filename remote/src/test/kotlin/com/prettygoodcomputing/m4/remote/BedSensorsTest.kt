package com.prettygoodcomputing.m4.remote

import android.hardware.Sensor
import android.hardware.SensorManager
import com.prettygoodcomputing.m4.testing.Covers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor

@RunWith(RobolectricTestRunner::class)
class BedSensorsTest {

    private val app = RuntimeEnvironment.getApplication()
    private val sensorManager = shadowOf(app.getSystemService(SensorManager::class.java))
    private val gravity = mutableListOf<Float>()

    private fun addSensor(type: Int) = ShadowSensor.newInstance(type).also { sensorManager.addSensor(it) }

    @Test
    @Covers(393)
    fun readsTheGravitySensorAlongTheScreenNormalAndNeverProximity() {
        val proximity = addSensor(Sensor.TYPE_PROXIMITY)
        val accelerometer = addSensor(Sensor.TYPE_ACCELEROMETER)
        val gravitySensor = addSensor(Sensor.TYPE_GRAVITY)
        val sensors = BedSensors(app) { gravity += it }
        sensors.start()
        assertTrue(sensorManager.hasListener(sensors, gravitySensor))
        assertFalse(sensorManager.hasListener(sensors, accelerometer))
        assertFalse(sensorManager.hasListener(sensors, proximity))
        sensorManager.sendSensorEventToListeners(SensorEventBuilder.newBuilder(gravitySensor, floatArrayOf(0.3f, -0.2f, -9.7f)).build())
        assertEquals(listOf(-9.7f), gravity)
    }

    @Test
    @Covers(393)
    fun fallsBackToTheAccelerometer() {
        val accelerometer = addSensor(Sensor.TYPE_ACCELEROMETER)
        val sensors = BedSensors(app) { gravity += it }
        sensors.start()
        assertTrue(sensorManager.hasListener(sensors, accelerometer))
    }

    @Test
    fun stopUnregisters() {
        addSensor(Sensor.TYPE_GRAVITY)
        val sensors = BedSensors(app) { gravity += it }
        sensors.start()
        sensors.stop()
        assertFalse(sensorManager.hasListener(sensors))
    }

    @Test
    fun noSensorRegistersNothing() {
        val sensors = BedSensors(app) { gravity += it }
        sensors.start()
        assertFalse(sensorManager.hasListener(sensors))
    }
}
