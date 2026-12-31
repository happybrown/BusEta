package com.happybrown.busarrival

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 홈 화면 위젯 레이아웃(RemoteViews) 안전 검사.
 *
 * RemoteViews 는 @RemoteView 로 등록된 클래스만 인플레이트할 수 있다. v0.7.3 상세 위젯은
 * 여백·구분선용 `<View>`(android.view.View)를 써서 삼성 One UI 위젯 선택 화면에서
 * "위젯을 추가할 수 없습니다"(InflateException: Class not allowed to be inflated android.view.View)
 * 로 실패했다. res/layout/widget_*.xml 을 실제 파일에서 읽어 같은 회귀를 막는다.
 */
class WidgetLayoutSafetyTest {

    /** RemoteViews 가 인플레이트할 수 있는 @RemoteView 클래스만 허용한다. */
    private val allowedTags = setOf(
        "LinearLayout", "FrameLayout", "RelativeLayout", "GridLayout",
        "TextView", "ImageView", "ImageButton", "Button",
        "Chronometer", "ProgressBar", "AnalogClock", "TextClock", "ViewFlipper"
    )

    private fun layoutDir(): File {
        var dir: File? = File("").absoluteFile
        repeat(5) {
            val d = dir ?: return@repeat
            listOf(File(d, "src/main/res/layout"), File(d, "app/src/main/res/layout"))
                .firstOrNull { it.isDirectory }?.let { return it }
            dir = d.parentFile
        }
        throw AssertionError("res/layout 디렉터리를 찾지 못했습니다 (cwd=${File("").absolutePath})")
    }

    private fun widgetLayouts(): Map<String, Element> {
        val files = layoutDir().listFiles { f ->
            f.isFile && f.name.startsWith("widget_") && f.name.endsWith(".xml")
        }?.sortedBy { it.name } ?: emptyList()
        assertEquals(
            "위젯 레이아웃은 widget_buseta.xml · widget_buseta_compact.xml 두 개여야 합니다",
            listOf("widget_buseta.xml", "widget_buseta_compact.xml"),
            files.map { it.name }
        )
        val factory = DocumentBuilderFactory.newInstance()
        return files.associate { f ->
            val doc = factory.newDocumentBuilder().parse(f)
            f.name to doc.documentElement
        }
    }

    private fun elements(root: Element): List<Element> {
        val out = ArrayList<Element>()
        fun walk(e: Element) {
            out.add(e)
            var c = e.firstChild
            while (c != null) {
                if (c is Element) walk(c)
                c = c.nextSibling
            }
        }
        walk(root)
        return out
    }

    private fun byId(root: Element, id: String): Element? =
        elements(root).firstOrNull { it.getAttribute("android:id") == "@+id/$id" }

    private fun visibility(e: Element): String =
        e.getAttribute("android:visibility").ifEmpty { "visible" }

    // ── 회귀 방지: RemoteViews 가 거부하는 태그가 하나라도 있으면 실패 ──

    @Test
    fun widgetLayoutsUseOnlyRemoteViewsSafeTags() {
        val layouts = widgetLayouts()
        val offenders = ArrayList<String>()
        for ((file, root) in layouts) {
            for (e in elements(root)) {
                if (e.tagName !in allowedTags) offenders += "$file: <${e.tagName}>"
            }
        }
        assertTrue(
            "RemoteViews 에서 허용되지 않는 태그(@RemoteView 아님): $offenders",
            offenders.isEmpty()
        )
    }

    @Test
    fun noPlainViewTagInAnyWidgetLayout() {
        for ((file, root) in widgetLayouts()) {
            val views = elements(root).filter { it.tagName == "View" }
            assertTrue("$file 에 <View> 태그가 ${views.size}개 있습니다", views.isEmpty())
        }
    }

    @Test
    fun detailDividerIsRemoteViewsSafe() {
        val root = widgetLayouts().getValue("widget_buseta.xml")
        val divider = byId(root, "widget_divider")
        assertNotNull("widget_divider 가 있어야 합니다", divider)
        assertEquals("FrameLayout", divider!!.tagName)
        assertEquals("1dp", divider.getAttribute("android:layout_height"))
        // WidgetUpdater 가 setBackgroundColor 로 라이트/다크 색을 덮어쓸 수 있어야 한다
        assertFalse(divider.getAttribute("android:id").isEmpty())
    }

    @Test
    fun detailHeaderStretchesUpdatedSoRefreshStaysAtEnd() {
        val root = widgetLayouts().getValue("widget_buseta.xml")
        val updated = byId(root, "widget_updated")
        val refresh = byId(root, "widget_refresh")
        assertNotNull(updated)
        assertNotNull(refresh)
        assertEquals("0dp", updated!!.getAttribute("android:layout_width"))
        assertEquals("1", updated.getAttribute("android:layout_weight"))
        // 여백용 <View> 없이도 둘이 같은 헤더 행의 형제이고 ↻ 가 마지막이다
        assertTrue(updated.parentNode === refresh!!.parentNode)
        assertEquals("widget_refresh", refresh.getAttribute("android:id").removePrefix("@+id/"))
    }

    // ── 위젯 선택 화면 미리보기: 기본 상태에서 배지·유형·좌석이 보여야 한다 ──

    @Test
    fun detailBadgesAndSeatAreVisibleByDefault() {
        val root = widgetLayouts().getValue("widget_buseta.xml")
        val type = byId(root, "widget_type")!!
        val seat = byId(root, "widget_seat")!!
        assertEquals("visible", visibility(type))
        assertEquals("visible", visibility(seat))
        assertEquals("직행", type.getAttribute("android:text"))
        assertEquals("23석 여유", seat.getAttribute("android:text"))
    }

    @Test
    fun compactSeatPillIsVisibleByDefault() {
        val root = widgetLayouts().getValue("widget_buseta_compact.xml")
        val seat = byId(root, "compact_seat")!!
        assertEquals("visible", visibility(seat))
        assertEquals("23석", seat.getAttribute("android:text"))
    }

    @Test
    fun detailPreviewPlaceholderTextsAreSet() {
        val root = widgetLayouts().getValue("widget_buseta.xml")
        assertEquals("판교역 · 낙생육교 방면", byId(root, "widget_station")!!.getAttribute("android:text"))
        assertEquals("7007-1번", byId(root, "widget_route")!!.getAttribute("android:text"))
        assertEquals("5분 후", byId(root, "widget_eta")!!.getAttribute("android:text"))
        assertEquals("다음 차 18분 · 15석", byId(root, "widget_next")!!.getAttribute("android:text"))
    }

    // ── WidgetUpdater 가 건드리는 모든 id 가 레이아웃에 있는지 ──

    @Test
    fun detailLayoutHasEveryIdUsedByUpdater() {
        val root = widgetLayouts().getValue("widget_buseta.xml")
        val ids = listOf(
            "widget_root", "widget_brand", "widget_updated", "widget_refresh",
            "widget_route", "widget_type", "widget_station", "widget_eta",
            "widget_seat", "widget_divider", "widget_next", "widget_hint"
        )
        for (id in ids) assertNotNull("widget_buseta.xml 에 @+id/$id 가 없습니다", byId(root, id))
    }

    @Test
    fun compactLayoutHasEveryIdUsedByUpdater() {
        val root = widgetLayouts().getValue("widget_buseta_compact.xml")
        val ids = listOf(
            "widget_root", "compact_route", "compact_meta", "compact_eta",
            "compact_seat", "compact_refresh"
        )
        for (id in ids) assertNotNull("widget_buseta_compact.xml 에 @+id/$id 가 없습니다", byId(root, id))
    }
}
