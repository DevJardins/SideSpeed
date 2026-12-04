package io.github.devjardins.sidespeed.launch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadLogsGrantGateTest {
    @Test fun grantsOnlyWhenNothingIsOnScreenAndNoRunIsActive() {
        assertTrue(mayGrantReadLogs(activitiesOnScreen = 0, measuring = null))
    }

    @Test fun waitsWhileASideSpeedScreenShows() {
        assertFalse(mayGrantReadLogs(activitiesOnScreen = 1, measuring = null))
    }

    @Test fun waitsDuringALaunchSequence() {
        assertFalse(mayGrantReadLogs(activitiesOnScreen = 0, measuring = "a.b"))
    }

    @Test fun waitsWhileRemoteJobRuns() {
        assertFalse(mayGrantReadLogs(activitiesOnScreen = 0, measuring = null, remoteRunning = true))
        assertTrue(mayGrantReadLogs(activitiesOnScreen = 0, measuring = null, remoteRunning = false))
    }
}
