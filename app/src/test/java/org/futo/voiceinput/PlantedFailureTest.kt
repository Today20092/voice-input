package org.futo.voiceinput

import org.junit.Assert.fail
import org.junit.Test

class PlantedFailureTest {
    @Test fun planted() = fail("planted: pr-ok must go red")
}
