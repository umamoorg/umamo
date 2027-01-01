package org.umamo.storage

import okio.Buffer
import okio.FileNotFoundException
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.ForwardingSink
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.Source
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Unit tests for [OkioAppStorage] over okio's in-memory FakeFileSystem. */
class OkioAppStorageTest {
	private fun storage(fileSystem: FileSystem): OkioAppStorage =
		OkioAppStorage(
			fileSystem = fileSystem,
			configDirectory = "/config".toPath(),
			dataDirectory = "/data".toPath(),
			cacheDirectory = "/cache".toPath(),
		)

	@Test
	fun writeThenReadRoundTripsUtf8Text() {
		val storage = storage(FakeFileSystem())
		val path = storage.configDirectory / "settings.json"

		storage.writeText(path, "{\"theme\":\"dark\", \"言語\":\"日本語\"}")

		assertEquals("{\"theme\":\"dark\", \"言語\":\"日本語\"}", storage.readText(path))
	}

	@Test
	fun writeCreatesMissingParentDirectories() {
		val fileSystem = FakeFileSystem()
		val storage = storage(fileSystem)
		val nested = storage.configDirectory / "keymaps" / "presets" / "custom.json"

		storage.writeText(nested, "{}")

		assertTrue(fileSystem.exists(storage.configDirectory / "keymaps" / "presets"))
		assertEquals("{}", storage.readText(nested))
	}

	@Test
	fun readReturnsNullForAMissingFile() {
		val storage = storage(FakeFileSystem())

		assertNull(storage.readText(storage.configDirectory / "absent.json"))
	}

	@Test
	fun existsTracksTheWrittenFile() {
		val storage = storage(FakeFileSystem())
		val path = storage.dataDirectory / "recent.json"

		assertFalse(storage.exists(path))
		storage.writeText(path, "[]")
		assertTrue(storage.exists(path))
	}

	@Test
	fun rewritingAFileReplacesItsContents() {
		val storage = storage(FakeFileSystem())
		val path = storage.configDirectory / "settings.json"

		storage.writeText(path, "first")
		storage.writeText(path, "second")

		assertEquals("second", storage.readText(path))
	}

	@Test
	fun bytesRoundTripIntoADirectoryThatWasNotThere() {
		val storage = storage(FakeFileSystem())
		val path = storage.cacheDirectory / "clipboard.uma"

		storage.writeBytes(path, byteArrayOf(0, -1, 127))

		assertContentEquals(byteArrayOf(0, -1, 127), storage.readBytes(path))
		assertEquals(listOf(path), storage.list(storage.cacheDirectory), "no temporary is left beside it")
	}

	@Test
	fun bytesOfAMissingFileAreNull() {
		val storage = storage(FakeFileSystem())

		assertNull(storage.readBytes(storage.cacheDirectory / "absent.uma"))
	}

	@Test
	fun aFileDeletedWhileItIsOpenedReadsAsMissing() {
		val disk = FakeFileSystem()
		val path = "/cache/clipboard.uma".toPath()
		storage(disk).writeBytes(path, byteArrayOf(1))
		val deletedMeanwhile =
			object : ForwardingFileSystem(disk) {
				override fun source(file: Path): Source {
					disk.delete(file)

					return super.source(file)
				}
			}

		assertNull(storage(deletedMeanwhile).readBytes(path))
	}

	@Test
	fun aFileThatIsThereAndCannotBeOpenedIsNotReadAsMissing() {
		val disk = FakeFileSystem()
		val path = "/cache/clipboard.uma".toPath()
		storage(disk).writeBytes(path, byteArrayOf(1))
		val refusing =
			object : ForwardingFileSystem(disk) {
				override fun source(file: Path): Source = throw FileNotFoundException("$file (Permission denied)")
			}

		assertFailsWith<IOException> { storage(refusing).readBytes(path) }
	}

	/** A view of [disk] on which every file opens and no byte can be written. */
	private fun full(disk: FileSystem): FileSystem =
		object : ForwardingFileSystem(disk) {
			override fun sink(file: Path, mustCreate: Boolean): Sink =
				object : ForwardingSink(super.sink(file, mustCreate)) {
					override fun write(source: Buffer, byteCount: Long): Unit = throw IOException("no space left on device")
				}
		}

	@Test
	fun aWriteThatFailsLeavesTheOldBytes() {
		val disk = FakeFileSystem()
		val path = "/cache/clipboard.uma".toPath()
		storage(disk).writeBytes(path, byteArrayOf(1, 2, 3))

		assertFailsWith<IOException> { storage(full(disk)).writeBytes(path, byteArrayOf(9)) }

		assertContentEquals(byteArrayOf(1, 2, 3), storage(disk).readBytes(path))
	}

	@Test
	fun aTextWriteThatFailsLeavesTheOldText() {
		val disk = FakeFileSystem()
		val path = "/config/settings.json".toPath()
		storage(disk).writeText(path, "{\"theme\":\"dark\"}")

		assertFailsWith<IOException> { storage(full(disk)).writeText(path, "{}") }

		assertEquals("{\"theme\":\"dark\"}", storage(disk).readText(path))
		assertEquals(listOf(path), disk.list("/config".toPath()), "no temporary is left beside it")
	}

	@Test
	fun aDirectoryIsListedAndAMissingOneIsEmpty() {
		val storage = storage(FakeFileSystem())
		assertEquals(emptyList(), storage.list(storage.cacheDirectory))

		storage.writeBytes(storage.cacheDirectory / "first", byteArrayOf(1))
		storage.writeBytes(storage.cacheDirectory / "second", byteArrayOf(2))

		assertEquals(setOf("first", "second"), storage.list(storage.cacheDirectory).mapTo(HashSet()) { path -> path.name })
	}

	@Test
	fun deletingSaysWhetherTheFileIsGone() {
		val disk = FakeFileSystem()
		val storage = storage(disk)
		val path = storage.cacheDirectory / "clipboard.uma"
		storage.writeBytes(path, byteArrayOf(1))
		val held =
			object : ForwardingFileSystem(disk) {
				override fun delete(path: Path, mustExist: Boolean): Unit = throw IOException("the file is open in another process")
			}

		assertFalse(storage(held).delete(path))
		assertTrue(storage.exists(path))
		assertTrue(storage.delete(path))
		assertFalse(storage.exists(path))
		assertTrue(storage.delete(path), "one that was never there is gone")
	}
}