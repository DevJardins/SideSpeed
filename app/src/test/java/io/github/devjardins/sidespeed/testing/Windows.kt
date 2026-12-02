package io.github.devjardins.sidespeed.testing

import org.junit.Assume

/** Skips the calling test on Windows, where the JVM cannot replace an existing file by rename (DataStore's file write). */
fun assumeNotWindows() {
    Assume.assumeFalse("Skipped on Windows: DataStore can't replace a file by rename there", System.getProperty("os.name").startsWith("Windows"))
}
