package com.toriwords.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the app's Baseline Profile: `./gradlew :app:generateBaselineProfile` with a device connected.
 * Covers cold start to the first screen; Home, Review and the capture sheet are added when those screens land.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = "com.toriwords") {
        pressHome()
        startActivityAndWait()
    }
}
