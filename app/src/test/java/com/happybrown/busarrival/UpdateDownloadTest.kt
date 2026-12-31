package com.happybrown.busarrival

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * The in-app updater's download half: the cancel flag wiring that v0.8.1 inverted (every
 * download stopped before its first chunk), and the SHA-256 check that must block and delete a
 * mismatching `.part` file.
 */
class UpdateDownloadTest {

    private fun payload(size: Int): ByteArray = ByteArray(size) { i -> (i * 31 + 7).toByte() }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("buseta-update-test").toFile()
        try {
            return block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- 취소 플래그 배선 (v0.8.1 회귀) ----

    @Test
    fun notCancelledLetsTheWholeStreamThrough() {
        // v0.8.1 버그: download()는 cancelled(false = 계속)를 stream의 active(true = 계속)로
        // 그대로 넘겨 첫 청크 전에 멈췄다. activeWhenNotCancelled({ false })는 true를 돌려줘야 한다.
        val data = payload(200_000)
        val out = ByteArrayOutputStream()
        val reads = mutableListOf<Long>()
        val result = UpdateStream.copy(
            ByteArrayInputStream(data), out, data.size.toLong(),
            UpdateStream.activeWhenNotCancelled { false },
            { read -> reads.add(read) }, chunk = 64 * 1024,
        )
        assertTrue("취소되지 않았으면 스트림이 끝까지 통과해야 한다", result is UpdateStream.Result.Done)
        assertArrayEquals(data, out.toByteArray())
        assertArrayEquals(sha256(data), (result as UpdateStream.Result.Done).digest)
        assertEquals(
            "청크(64KiB)마다 진행률이 올라가고 마지막에 전체 크기가 온다",
            listOf(65_536L, 131_072L, 196_608L, 200_000L),
            reads,
        )
    }

    @Test
    fun cancelledStopsBeforeTheFirstChunk() {
        val data = payload(10_000)
        val out = ByteArrayOutputStream()
        var onReadCalled = 0
        val result = UpdateStream.copy(
            ByteArrayInputStream(data), out, data.size.toLong(),
            UpdateStream.activeWhenNotCancelled { true },
            { onReadCalled++ },
        )
        assertEquals(UpdateStream.Result.Cancelled, result)
        assertEquals("한 바이트도 쓰지 않는다", 0, out.size())
        assertEquals("진행률 콜백도 부르지 않는다", 0, onReadCalled)
    }

    @Test
    fun cancelMidStreamStopsAtTheNextChunk() {
        val data = payload(200_000)
        val out = ByteArrayOutputStream()
        var cancel = false
        val result = UpdateStream.copy(
            ByteArrayInputStream(data), out, data.size.toLong(),
            UpdateStream.activeWhenNotCancelled { cancel },
            { cancel = true }, chunk = 64 * 1024,
        )
        assertEquals(UpdateStream.Result.Cancelled, result)
        assertEquals("첫 청크 뒤 다음 청크 전에 멈춘다", 65_536, out.size())
    }

    @Test
    fun activeHelperIsTheOppositeOfCancelled() {
        assertTrue("cancelled=false면 active=true", UpdateStream.activeWhenNotCancelled { false }())
        assertFalse("cancelled=true면 active=false", UpdateStream.activeWhenNotCancelled { true }())
    }

    @Test
    fun wrongSizeIsRejected() {
        val short = UpdateStream.copy(
            ByteArrayInputStream(payload(1000)), ByteArrayOutputStream(), 1001,
            { true }, {},
        )
        assertEquals("덜 받으면 실패", UpdateStream.Result.WrongSize, short)

        val long = UpdateStream.copy(
            ByteArrayInputStream(payload(1001)), ByteArrayOutputStream(), 1000,
            { true }, {},
        )
        assertEquals("더 받아도 실패", UpdateStream.Result.WrongSize, long)
    }

    // ---- SHA-256 검증과 .part 삭제 ----

    @Test
    fun matchingDigestKeepsThePartFile() {
        withTempDir { dir ->
            val data = payload(4096)
            val part = File(dir, "BusEta-0.8.2-release.apk.part").apply { writeBytes(data) }
            val expected = hex(sha256(data))

            assertNull("대소문자만 다른 hex도 같은 해시로 본다",
                UpdateDownload.verifyDigest(part, sha256(data), expected.uppercase()))
            assertTrue("검증을 통과한 .part는 남아 설치 단계로 넘어간다", part.isFile)
        }
    }

    @Test
    fun wrongDigestBlocksWithVerifyAndDeletesThePartFile() {
        withTempDir { dir ->
            val data = payload(4096)
            val part = File(dir, "BusEta-0.8.2-release.apk.part").apply { writeBytes(data) }
            val expected = hex(sha256(payload(4096).also { it[100] = (it[100] + 1).toByte() }))

            val failure = UpdateDownload.verifyDigest(part, sha256(data), expected)
            assertEquals("해시가 다르면 Failure.VERIFY", UpdateDownload.Failure.VERIFY, failure)
            assertFalse("해시가 틀린 .part는 남기지 않는다", part.exists())
        }
    }

    @Test
    fun releaseWithoutAnyDigestKeepsThePartFile() {
        // 릴리스가 해시를 전혀 싣지 않은 경우: 기존 동작대로 여기서는 거르지 않고
        // 크기·패키지명·버전·서명 키 검사(isUpdateForThisApp)가 이어진다.
        withTempDir { dir ->
            val part = File(dir, "BusEta-0.8.2-release.apk.part").apply { writeBytes(payload(128)) }
            assertNull(UpdateDownload.verifyDigest(part, sha256(payload(128)), null))
            assertTrue(part.isFile)
        }
    }

    @Test
    fun releaseAssetDigestIsFilledAndCheckedAgainstDownloadedBytes() {
        // GitHub Release JSON의 asset digest(sha256:...)가 apk.sha256으로 들어와
        // expected != null 경로(SHA-256 검증)가 실제로 도는지, 틀린 바이트는 막히는지 본다.
        val apkBytes = payload(50_000)
        val digestHex = hex(sha256(apkBytes))
        val base = "https://github.com/happybrown/BusEta/releases/download/v0.8.2/"
        val asset = JSONObject().apply {
            put("name", "BusEta-0.8.2-release.apk")
            put("size", apkBytes.size.toLong())
            put("browser_download_url", base + "BusEta-0.8.2-release.apk")
            put("digest", "sha256:$digestHex")
        }
        val json = JSONObject().apply {
            put("tag_name", "v0.8.2")
            put("html_url", "https://github.com/happybrown/BusEta/releases/tag/v0.8.2")
            put("draft", false)
            put("prerelease", false)
            put("published_at", "2026-12-31T09:30:00Z")
            put("body", "## 바뀐 것\n- 인앱 업데이트 다운로드 수정\n")
            put("assets", JSONArray().put(asset))
        }.toString()

        val release = UpdateCheck.parse(json, "0.8.1")
        assertNotNull(release)
        val apk = release!!.apk
        assertNotNull(apk)
        assertEquals("asset digest가 apk.sha256에 그대로 들어온다", digestHex, apk!!.sha256)
        assertNull("digest가 있으면 .sha256 파일을 따로 받지 않는다", apk.sha256Url)

        withTempDir { dir ->
            val part = File(dir, apk.name + ".part").apply { writeBytes(apkBytes) }
            val result = UpdateStream.copy(
                ByteArrayInputStream(part.readBytes()), ByteArrayOutputStream(), apk.size,
                UpdateStream.activeWhenNotCancelled { false }, {},
            )
            assertTrue(result is UpdateStream.Result.Done)
            val digest = (result as UpdateStream.Result.Done).digest
            assertNull("받은 파일의 SHA-256이 릴리스 digest와 같으면 통과",
                UpdateDownload.verifyDigest(part, digest, apk.sha256))
            assertTrue(part.isFile)

            // 한 바이트라도 바뀌면(변조·손상) VERIFY로 막고 .part를 지운다.
            val tampered = apkBytes.copyOf().also { it[1234] = (it[1234] + 1).toByte() }
            val bad = UpdateDownload.verifyDigest(part, sha256(tampered), apk.sha256)
            assertEquals(UpdateDownload.Failure.VERIFY, bad)
            assertFalse("변조된 .part는 삭제된다", part.exists())
        }
    }
}
