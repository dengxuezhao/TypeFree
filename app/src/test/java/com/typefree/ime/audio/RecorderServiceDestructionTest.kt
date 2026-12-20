package com.typefree.ime.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RecorderServiceDestructionTest {
    @Test
    fun destroyingServiceClosesWavEvenWhenIoIsBusy() = runBlocking {
        val file = File.createTempFile("recorder-destroy", ".wav")
        val recorder = WavAudioRecorder.createForTesting(file)
        val parent = SupervisorJob()
        // Like Main.immediate on the service thread, start cleanup inline up to the IO hop.
        val scope = CoroutineScope(parent + Dispatchers.Unconfined)
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        try {
            recorder.startSimulatedRecordingForTesting(scope, readFrame = {
                reading.countDown()
                resume.await(5, TimeUnit.SECONDS)
                -1
            }).getOrThrow()
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            val wav = WavAudioRecorder::class.java.getDeclaredField("activeDiskFile").run {
                isAccessible = true
                get(recorder) as RandomAccessFile
            }
            val descriptor = wav.fd
            assertTrue(descriptor.valid())
            recorder.cancelOnServiceDestroy(scope)
            scope.cancel()
            resume.countDown()
            withTimeout(5_000) { parent.join() }
            assertFalse("WAV descriptor still open after service shutdown", descriptor.valid())
        } finally {
            resume.countDown()
            scope.cancel()
            recorder.cancelRecording()
            file.delete()
        }
    }
}
