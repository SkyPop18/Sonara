/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.desktop.player

import com.ozyern.exhale.desktop.data.DownloadedPlaylist
import com.ozyern.exhale.desktop.ui.CollectionDownloadAction
import com.ozyern.exhale.desktop.ui.library.LibrarySection
import com.ozyern.exhale.desktop.ui.shell.SidebarItem
import com.ozyern.exhale.innertube.models.Artist
import com.ozyern.exhale.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SongDownloaderAndSectionTest {
    private fun sampleSong(
        id: String = "abc123",
        title: String = "Kyon / Barfi?",
        artist: String = "Pritam: Papon",
    ) = SongItem(
        id = id,
        title = title,
        artists = listOf(Artist(name = artist, id = "ar1")),
        thumbnail = "https://example.com/art.jpg",
        duration = 265,
    )

    @Test
    fun sanitizedBaseNameStripsIllegalWindowsFilenameChars() {
        val name = SongDownloader.sanitizedBaseName(sampleSong())
        assertTrue(name.none { it in "\\/:*?\"<>|" })
        assertEquals("Pritam_ Papon - Kyon _ Barfi_", name)
    }

    @Test
    fun findLocalFileInDirFindsValidAudioAndIgnoresEmptyOrPartFiles() {
        val tmpDir = Files.createTempDirectory("sonara-dl-test").toFile()
        try {
            val song = sampleSong(id = "song1", title = "Reflections", artist = "The Neighbourhood")
            val base = SongDownloader.sanitizedBaseName(song)

            // Empty file and .part file are ignored.
            File(tmpDir, "$base.m4a.part").writeBytes(byteArrayOf(1, 2, 3))
            File(tmpDir, "$base.m4a").writeBytes(byteArrayOf())
            assertNull(SongDownloader.findLocalFileInDir(tmpDir, song))

            // Non-empty downloaded audio file is resolved cleanly.
            val realFile = File(tmpDir, "$base.m4a").apply { writeBytes(byteArrayOf(10, 20, 30, 40)) }
            val found = SongDownloader.findLocalFileInDir(tmpDir, song)
            assertNotNull(found)
            assertEquals(realFile.absolutePath, found!!.absolutePath)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun extensionMappingCoversExpectedAudioMimeTypes() {
        assertEquals(".m4a", SongDownloader.extensionForMime("audio/mp4; codecs=\"mp4a.40.2\""))
        assertEquals(".opus", SongDownloader.extensionForMime("audio/webm; codecs=\"opus\""))
        assertEquals(".flac", SongDownloader.extensionForMime("audio/flac"))
    }

    @Test
    fun downloadedSectionAndPlaylistModelsAreWiredCorrectly() {
        assertEquals(LibrarySection.Downloaded, SidebarItem.Downloaded.section)
        assertEquals("Downloaded", SidebarItem.Downloaded.label)
        assertEquals("Downloaded", LibrarySection.Downloaded.title)

        val pl = DownloadedPlaylist(
            id = "PLtest",
            name = "Akshat",
            author = "Akshat",
            thumbnail = null,
            songIds = listOf("s1", "s2"),
        )
        assertEquals(listOf("s1", "s2"), pl.songIds)

        var clicked = false
        val action = CollectionDownloadAction(
            isDownloaded = false,
            isDownloading = false,
            onClick = { clicked = true },
        )
        action.onClick()
        assertTrue(clicked)
    }
}
