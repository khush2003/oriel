package app.oriel.playback.lab

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.playback.MediaItems
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Measures playback over every network in [Nets] at 1×, 2× and 3×, on Auto's ladder (`abr`), on the
 * fixed-quality streams that play when no ladder is offered (`av`) and at a height picked by hand (`pick`), and writes the table to `app/build/lab/<label>.tsv`. Asserts nothing.
 * Opt-in, as it takes real time: `-Plab=<label>`; `-PlabOnly=abr/collapse` narrows it.
 */
@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w411dp-h914dp-420dpi")
class PlaybackLabTest {
    @get:Rule
    val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    @Test
    fun measure() {
        val label = System.getProperty("oriel.lab") ?: "false"
        assumeTrue("lab run (-Plab=<label>)", label != "false")
        val only = System.getProperty("oriel.labOnly")?.split(',').orEmpty()
        val scenarios = ArrayList<Scenario>()
        for ((path, auto) in listOf(MediaItems.KIND_ABR to true, MediaItems.KIND_AV to true, MediaItems.KIND_ABR to false, MediaItems.KIND_AV to false)) for (speed in listOf(1f, 2f, 3f)) {
            scenarios += Nets.ALL.map { Scenario(it, speed, path, auto) }.filter { s -> only.isEmpty() || only.any { it in s.name } }
        }
        val results = scenarios.chunked(Nets.ALL.size).flatMap { LabRun.run(ApplicationProvider.getApplicationContext(), it, WALL_MS) }
        val table = (listOf(Result.HEADER) + results.map { it.row() }).joinToString("\n")
        println(table)
        File("build/lab").apply { mkdirs() }.resolve("$label.tsv").writeText(table + "\n")
    }

    private companion object {
        const val WALL_MS = 75_000L
    }
}
