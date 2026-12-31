package com.happybrown.busarrival

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {

    private val digestHex = "a7aa3dab3850aca93ade750f7e0ec740d60339e5ccf94ff853ba3790252e3f37"
    private val base = "https://github.com/happybrown/BusEta/releases/download/v0.8.0/"

    private fun asset(
        name: String,
        size: Long = 5_739_506L,
        digest: String? = "sha256:$digestHex",
        url: String? = null,
    ): JSONObject = JSONObject().apply {
        put("name", name)
        put("size", size)
        put("browser_download_url", url ?: (base + name))
        if (digest != null) put("digest", digest)
    }

    private fun releaseJson(
        tag: String = "v0.8.0",
        htmlUrl: String = "https://github.com/happybrown/BusEta/releases/tag/v0.8.0",
        draft: Boolean = false,
        prerelease: Boolean = false,
        body: String = "## What's Changed\n* feat: something by @happybrown in https://github.com/happybrown/BusEta/pull/1\n",
        assets: JSONArray = JSONArray(),
    ): String = JSONObject().apply {
        put("tag_name", tag)
        put("html_url", htmlUrl)
        put("draft", draft)
        put("prerelease", prerelease)
        put("published_at", "2026-12-31T07:15:33Z")
        put("body", body)
        put("assets", assets)
    }.toString()

    // ---- 버전 비교 ----

    @Test
    fun compareOrdersVersionsPartByPart() {
        assertTrue(UpdateCheck.compare("0.7.7", "0.8.0") < 0)
        assertTrue(UpdateCheck.compare("0.8.0", "0.7.7") > 0)
        assertTrue(UpdateCheck.compare("0.8.9", "0.8.10") < 0)
        assertTrue(UpdateCheck.compare("0.9.0", "0.8.9") > 0)
        assertTrue(UpdateCheck.compare("1.0.0", "0.99.99") > 0)
        assertEquals(0, UpdateCheck.compare("0.8.0", "0.8.0"))
    }

    @Test
    fun compareIgnoresPrefixMissingPartsAndBuildSuffix() {
        assertEquals(0, UpdateCheck.compare("v0.8.0", "0.8.0"))
        assertEquals(0, UpdateCheck.compare("0.8.0-release", "0.8.0"))
        assertEquals(0, UpdateCheck.compare("0.8.0-debug", "0.8.0"))
        assertEquals(0, UpdateCheck.compare("0.8", "0.8.0"))
        // 숫자가 아닌 부분은 0으로 쳐서, 망가진 버전이 진짜 버전보다 위로 가면 안 된다.
        assertEquals(0, UpdateCheck.compare("0.8.x", "0.8.0"))
        assertTrue(UpdateCheck.compare("0.8.x", "0.8.1") < 0)
    }

    @Test
    fun downloadedArchiveVersionNameMustBeNewer() {
        assertTrue(UpdateDownload.newerVersionName("0.8.0", "0.7.7"))
        assertTrue(UpdateDownload.newerVersionName("v0.8.0", "0.7.7"))
        assertFalse("같은 버전", UpdateDownload.newerVersionName("0.7.7", "0.7.7"))
        assertFalse("더 낮은 버전", UpdateDownload.newerVersionName("0.7.6", "0.7.7"))
        assertFalse("이름 없음", UpdateDownload.newerVersionName(null, "0.7.7"))
        assertFalse("설치 버전 이름 없음", UpdateDownload.newerVersionName("0.8.0", null))
    }

    // ---- 릴리스 JSON 파싱 ----

    @Test
    fun parsePicksSignedReleaseApkAndDigest() {
        val assets = JSONArray()
            .put(asset("BusEta-0.8.0.apk", digest = null))
            .put(asset("BusEta-0.8.0-unsigned.apk"))
            .put(asset("BusEta-0.8.0-debug.apk"))
            .put(asset("BusEta-0.8.0-release.apk"))

        val release = UpdateCheck.parse(releaseJson(assets = assets), "0.7.7")
        assertNotNull(release)
        assertEquals("0.8.0", release!!.version)
        assertEquals("https://github.com/happybrown/BusEta/releases/tag/v0.8.0", release.page)
        assertEquals("2026-12-31T07:15:33Z", release.publishedAt)
        val apk = release.apk
        assertNotNull(apk)
        assertEquals("BusEta-0.8.0-release.apk", apk!!.name)
        assertEquals(base + "BusEta-0.8.0-release.apk", apk.url)
        assertEquals(5_739_506L, apk.size)
        assertEquals(digestHex, apk.sha256)
        assertNull("digest 가 있으면 따로 .sha256 파일을 받지 않는다", apk.sha256Url)
        assertEquals(listOf("feat: something"), release.notes)
    }

    @Test
    fun parseSkipsUnsignedDebugAndNonReleaseApks() {
        val assets = JSONArray()
            .put(asset("BusEta-0.8.0-unsigned.apk"))
            .put(asset("BusEta-0.8.0-debug.apk"))
            .put(asset("BusEta-0.8.0.apk"))
            .put(asset("BusEta-0.8.0-release.apk.sha256", digest = null))
            .put(JSONObject().apply {
                put("name", "buseta-source.zip")
                put("size", 100L)
                put("browser_download_url", base + "buseta-source.zip")
            })

        val release = UpdateCheck.parse(releaseJson(assets = assets), "0.7.7")
        assertNotNull("릴리스 자체는 유효하다", release)
        assertNull("debug·unsigned·release 없는 APK 는 설치 대상이 아니다", release!!.apk)
    }

    @Test
    fun parseFallsBackToAnotherReleaseApk() {
        val assets = JSONArray()
            .put(asset("BusEta-0.8.0-apk-release-signed.apk", digest = null))
            .put(asset("other-release.apk", digest = null))

        val release = UpdateCheck.parse(releaseJson(assets = assets), "0.7.7")
        assertEquals("BusEta-0.8.0-apk-release-signed.apk", release?.apk?.name)

        val otherOnly = JSONArray().put(asset("other-release.apk", digest = null))
        assertEquals("other-release.apk", UpdateCheck.parse(releaseJson(assets = otherOnly), "0.7.7")?.apk?.name)
    }

    @Test
    fun parseIgnoresApksWithWrongHostUrlOrSize() {
        val hijacked = JSONArray().put(
            asset("BusEta-0.8.0-release.apk", url = "https://evil.example/BusEta-0.8.0-release.apk")
        )
        assertNull(UpdateCheck.parse(releaseJson(assets = hijacked), "0.7.7")?.apk)

        val httpUrl = JSONArray().put(
            asset("BusEta-0.8.0-release.apk", url = "http://github.com/happybrown/BusEta/releases/download/v0.8.0/BusEta-0.8.0-release.apk")
        )
        assertNull(UpdateCheck.parse(releaseJson(assets = httpUrl), "0.7.7")?.apk)

        val zeroSize = JSONArray().put(asset("BusEta-0.8.0-release.apk", size = 0L))
        assertNull(UpdateCheck.parse(releaseJson(assets = zeroSize), "0.7.7")?.apk)

        val otherVersion = JSONArray().put(
            asset("BusEta-0.8.0-release.apk", url = "https://github.com/happybrown/BusEta/releases/download/v0.7.7/BusEta-0.8.0-release.apk")
        )
        assertNull(UpdateCheck.parse(releaseJson(assets = otherVersion), "0.7.7")?.apk)
    }

    @Test
    fun parseRejectsDraftPrereleaseOldAndMalformedReleases() {
        assertNull(UpdateCheck.parse(releaseJson(draft = true), "0.7.7"))
        assertNull(UpdateCheck.parse(releaseJson(prerelease = true), "0.7.7"))
        assertNull("같은 버전은 새 버전이 아니다", UpdateCheck.parse(releaseJson(tag = "v0.7.7"), "0.7.7"))
        assertNull("이미 최신(더 높은 설치 버전)", UpdateCheck.parse(releaseJson(tag = "v0.7.6"), "0.7.7"))
        assertNull("접미사가 붙은 태그는 정식 버전이 아니다", UpdateCheck.parse(releaseJson(tag = "v0.8.0-beta"), "0.7.7"))
        assertNull("망가진 JSON", UpdateCheck.parse("{not json", "0.7.7"))
        assertNull(
            "저장소 릴리스 경로가 아닌 페이지",
            UpdateCheck.parse(releaseJson(htmlUrl = "https://evil.example/happybrown/BusEta/releases/tag/v0.8.0"), "0.7.7")
        )
        // v 접두사가 없는 태그도 버전으로 본다.
        assertEquals("0.8.0", UpdateCheck.parse(releaseJson(tag = "0.8.0"), "0.7.7")?.version)
    }

    @Test
    fun isReleaseTellsAnAnswerFromNoAnswer() {
        assertTrue(UpdateCheck.isRelease(releaseJson(tag = "v0.7.7")))
        assertFalse(UpdateCheck.isRelease("{\"message\":\"Not Found\"}"))
        assertFalse(UpdateCheck.isRelease("not json"))
    }

    @Test
    fun digestComesFromShaAssetOrBodyWhenAssetHasNone() {
        val shaName = "BusEta-0.8.0-release.apk.sha256"
        val assets = JSONArray()
            .put(asset("BusEta-0.8.0-release.apk", digest = null))
            .put(asset(shaName, size = 90L, digest = null))
        val release = UpdateCheck.parse(releaseJson(assets = assets), "0.7.7")
        val apk = release?.apk
        assertNotNull(apk)
        assertNull(apk!!.sha256)
        assertEquals(base + shaName, apk.sha256Url)

        val bodyWithSha = "## What's Changed\n* fix: y\n\nSHA-256: $digestHex\n"
        val fromBody = UpdateCheck.parse(
            releaseJson(body = bodyWithSha, assets = JSONArray().put(asset("BusEta-0.8.0-release.apk", digest = null))),
            "0.7.7"
        )
        assertEquals(digestHex, fromBody?.apk?.sha256)

        // 모르는 해시 알고리즘은 무시하고 노트 / 체크섬 파일로 넘어간다.
        val unknownAlgo = JSONArray().put(asset("BusEta-0.8.0-release.apk", digest = "sha512:abcd"))
        assertNull(UpdateCheck.parse(releaseJson(assets = unknownAlgo), "0.7.7")?.apk?.sha256)
    }

    // ---- 체크섬 ----

    @Test
    fun sha256OfReadsAMatchingChecksumFile() {
        assertEquals(digestHex, UpdateCheck.sha256Of("$digestHex  BusEta-0.8.0-release.apk\n", "BusEta-0.8.0-release.apk"))
        assertEquals(digestHex, UpdateCheck.sha256Of("${digestHex.uppercase()} *BusEta-0.8.0-release.apk", "BusEta-0.8.0-release.apk"))
        assertEquals(digestHex, UpdateCheck.sha256Of(digestHex, "BusEta-0.8.0-release.apk"))
        assertNull("다른 파일 이름", UpdateCheck.sha256Of("$digestHex  BusEta-0.7.7-release.apk", "BusEta-0.8.0-release.apk"))
        assertNull("64자리 hex가 아님", UpdateCheck.sha256Of("abc123  BusEta-0.8.0-release.apk", "BusEta-0.8.0-release.apk"))
        assertNull("빈 파일", UpdateCheck.sha256Of("", "BusEta-0.8.0-release.apk"))
    }

    @Test
    fun parseDigestAcceptsOnlySha256Hex() {
        assertEquals(digestHex, UpdateCheck.parseDigest("sha256:$digestHex"))
        assertEquals(digestHex, UpdateCheck.parseDigest("SHA256:${digestHex.uppercase()}"))
        assertNull(UpdateCheck.parseDigest("sha512:$digestHex"))
        assertNull(UpdateCheck.parseDigest("sha256:nothex"))
    }

    // ---- 릴리스 노트 ----

    @Test
    fun notesPreferKoreanSectionWhenAsked() {
        val body = "## English\n- English line\n\n## 한국어\n- 한국어 줄\n"
        assertEquals(listOf("한국어 줄"), UpdateCheck.parseNotes(body, korean = true))
        assertEquals(listOf("English line"), UpdateCheck.parseNotes(body, korean = false))
    }

    @Test
    fun notesPreferBakedKoreanSectionOfBusEtaReleases() {
        // 실제 v0.7.7 릴리스 본문과 같은 모양 (CRLF, "## 바뀐 것" + 자동 생성 "## What's Changed")
        val body = "## 바뀐 것\r\n" +
            "- **알림 시간대 시작 예약**: 다음 알림 시간대가 시작되는 시각에 맞춰 한 번 깨웁니다\r\n" +
            "- **알림 점검**: 설정 탭에 배터리 최적화 상태와 마지막 자동 확인 시각\r\n" +
            "\r\n전체 변경: https://github.com/happybrown/BusEta/pull/17\r\n\r\n" +
            "## What's Changed\r\n" +
            "* feat: 다음 알림 시간대 시작 예약 (v0.7.7) by @happybrown in https://github.com/happybrown/BusEta/pull/17\r\n\r\n" +
            "**Full Changelog**: https://github.com/happybrown/BusEta/compare/v0.7.6...v0.7.7"
        assertEquals(
            listOf(
                "알림 시간대 시작 예약: 다음 알림 시간대가 시작되는 시각에 맞춰 한 번 깨웁니다",
                "알림 점검: 설정 탭에 배터리 최적화 상태와 마지막 자동 확인 시각"
            ),
            UpdateCheck.parseNotes(body, korean = true)
        )
        // 영어를 고르면 English 섹션이 없으므로 첫 불릿 섹션(한국어 본문)으로 떨어진다.
        assertEquals(
            listOf(
                "알림 시간대 시작 예약: 다음 알림 시간대가 시작되는 시각에 맞춰 한 번 깨웁니다",
                "알림 점검: 설정 탭에 배터리 최적화 상태와 마지막 자동 확인 시각"
            ),
            UpdateCheck.parseNotes(body, korean = false)
        )
    }

    @Test
    fun notesCleanGitHubAutoGeneratedChangelog() {
        val body = """
            ## What's Changed
            * fix(update): 인앱 업데이트 추가 by @happybrown in https://github.com/happybrown/BusEta/pull/18
            * **feat(update)**: PackageInstaller 설치 by @happybrown in https://github.com/happybrown/BusEta/pull/19

            **Full Changelog**: https://github.com/happybrown/BusEta/compare/v0.7.7...v0.8.0
        """.trimIndent()
        assertEquals(
            listOf("fix(update): 인앱 업데이트 추가", "feat(update): PackageInstaller 설치"),
            UpdateCheck.parseNotes(body, korean = true)
        )
    }

    @Test
    fun notesFallBackToPlainLinesWithoutBullets() {
        val body = "## Notes\n- first item\n  continued here\n- second\n"
        assertEquals(listOf("first item continued here", "second"), UpdateCheck.parseNotes(body, korean = true))
        assertEquals(emptyList<String>(), UpdateCheck.parseNotes("", korean = true))
    }

    // ---- URL 허용 목록 ----

    @Test
    fun allowedHostsAcceptGitHubHttpsUrls() {
        assertTrue(UpdateHttp.isAllowedUrl("https://api.github.com/repos/happybrown/BusEta/releases/latest"))
        assertTrue(UpdateHttp.isAllowedUrl(base + "BusEta-0.8.0-release.apk"))
        assertTrue(UpdateHttp.isAllowedUrl("https://objects.githubusercontent.com/github-production-release-asset/1/2?X-Amz-Signature=abc"))
        assertTrue(UpdateHttp.isAllowedUrl("https://release-assets.githubusercontent.com/github-production-release-asset/1/2"))
    }

    @Test
    fun allowedHostsRejectHttpOtherHostsAndTricks() {
        assertFalse(UpdateHttp.isAllowedUrl("http://api.github.com/repos/happybrown/BusEta/releases/latest"))
        assertFalse(UpdateHttp.isAllowedUrl("https://evil.example/releases/latest"))
        assertFalse(UpdateHttp.isAllowedUrl("https://api.github.com.evil.example/releases/latest"))
        assertFalse(UpdateHttp.isAllowedUrl("https://github.com.evil.example/x"))
        assertFalse("userinfo trick", UpdateHttp.isAllowedUrl("https://api.github.com@evil.example/x"))
        assertFalse("userinfo before host", UpdateHttp.isAllowedUrl("https://evil.example@api.github.com/x"))
        assertFalse("explicit port", UpdateHttp.isAllowedUrl("https://api.github.com:8443/x"))
        assertFalse("explicit 443", UpdateHttp.isAllowedUrl("https://api.github.com:443/x"))
        assertFalse("fragment", UpdateHttp.isAllowedUrl("https://api.github.com/x#frag"))
        assertFalse("backslash trick", UpdateHttp.isAllowedUrl("https://api.github.com\\@evil.example/x"))
        assertFalse("whitespace", UpdateHttp.isAllowedUrl("https://api.github.com/repos/ happy"))
        assertFalse("ftp", UpdateHttp.isAllowedUrl("ftp://api.github.com/x"))
        assertFalse("empty", UpdateHttp.isAllowedUrl(""))
        assertFalse("not a url", UpdateHttp.isAllowedUrl("javascript:alert(1)"))
    }
}
