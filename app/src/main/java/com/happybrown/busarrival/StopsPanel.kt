package com.happybrown.busarrival

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Calendar

/**
 * 정류장 탭: 등록한 정류장·운행 시간·알림 기준을 한곳에서 관리한다.
 * 카드를 누르면 수정 화면이 열리고, 켜기/끄기·고정·순서·복제·삭제·1회 알림을 바로 다룬다.
 */
class StopsPanel(private val host: MainActivity, private val prefs: Prefs) {

    enum class Filter(val label: String) { ALL("전체"), ON("켜짐"), OFF("꺼짐"), REST("오늘 쉼") }

    private lateinit var root: LinearLayout
    private lateinit var summaryCard: LinearLayout
    private lateinit var summaryText: TextView
    private lateinit var filterRow: LinearLayout
    private lateinit var listWrap: LinearLayout
    private lateinit var emptyCard: LinearLayout
    private lateinit var bottomAdd: TextView

    private var settings: List<BusSetting> = emptyList()
    private var filter: Filter = Filter.ALL
    private var lastSignature: String = ""

    fun build(): View {
        root = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        host.applyTopInsetPadding(root, 16, 8, 16, 24)

        // ── 머리글 ──
        val header = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(10))
        }
        val titleCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(host.tv("정류장", 26f, host.pal.text, true))
        titleCol.addView(host.tv("등록한 정류장과 운행 시간을 관리해요", 12.5f, host.pal.dim).apply {
            setPadding(0, host.dp(4), 0, 0)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(host.pill("＋ 추가", host.pal.primary, host.pal.onPrimary, size = 13.5f, hPad = 13, vPad = 10) {
            host.openEditor(null)
        })
        root.addView(header)

        // ── 요약 + 필터 ──
        summaryCard = host.card(radiusDp = 22f, fill = host.pal.surface, stroke = host.pal.border, elev = 0)
        summaryText = host.tv("", 13.5f, host.pal.text, true)
        summaryCard.addView(summaryText)
        filterRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, host.dp(10), 0, 0)
        }
        summaryCard.addView(filterRow)
        root.addView(summaryCard, host.lpMatch(top = 4))

        // ── 목록 ──
        listWrap = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listWrap)

        // ── 빈 상태 ──
        emptyCard = host.card(radiusDp = 24f).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(host.dp(20), host.dp(24), host.dp(20), host.dp(24))
            visibility = View.GONE
        }
        emptyCard.addView(host.tv("🚌", 42f, host.pal.text))
        emptyCard.addView(host.tv("아직 등록한 정류장이 없어요", 16f, host.pal.text, true).apply {
            setPadding(0, host.dp(10), 0, 0)
        })
        emptyCard.addView(host.tv("노선 번호로 검색해 출퇴근 정류장을 추가해 보세요.", 13f, host.pal.dim).apply {
            setPadding(0, host.dp(6), 0, 0)
            gravity = Gravity.CENTER
        })
        emptyCard.addView(host.primaryPill("첫 정류장 추가") { host.openEditor(null) }, host.lpMatch(top = 14))
        root.addView(emptyCard, host.lpMatch(top = 12))

        // ── 목록 아래 추가 버튼 ──
        bottomAdd = host.pill("＋ 새 정류장 추가", host.pal.primarySoft, host.pal.primarySoftText, size = 14.5f, hPad = 14, vPad = 13) {
            host.openEditor(null)
        }
        root.addView(bottomAdd, host.lpMatch(top = 14))

        refresh(force = true)
        return ScrollView(host).apply {
            setBackgroundColor(host.pal.bg)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        }
    }

    // ───────── 상태 갱신 ─────────

    private fun signatureFor(fresh: List<BusSetting>, today: String): String {
        val sb = StringBuilder()
        for (s in fresh) sb.append(s.toJson().toString()).append('#')
        sb.append("|d=").append(today)
        for (s in fresh) sb.append("|s=").append(s.id).append(':').append(prefs.stateOf(s.id).toString())
        sb.append("|o=").append(
            prefs.oneOffs().joinToString(",") { "${it.id}:${it.settingId}:${it.thresholdMin}:${it.expiresAt}" }
        )
        sb.append("|r=").append(prefs.autoDisableRadiusM)
        sb.append("|l=").append(host.myLocKey())
        return sb.toString()
    }

    /** 바뀐 내용이 있을 때만 다시 그린다 (탭을 오갈 때 불필요한 재구성·스크롤 튐 방지) */
    fun refresh(force: Boolean = false) {
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val fresh = prefs.loadSettings()
        val sig = signatureFor(fresh, today)
        if (!force && sig == lastSignature) return
        lastSignature = sig
        settings = fresh
        render(today)
    }

    private fun render(today: String) {
        val pal = host.pal
        val restingIds = settings.filter { ScheduleLogic.isRestingToday(prefs.stateOf(it.id), today) }
            .map { it.id }.toSet()
        val onCount = settings.count { it.enabled }
        val offCount = settings.size - onCount
        val restCount = restingIds.size
        val hasAny = settings.isNotEmpty()

        summaryCard.visibility = if (hasAny) View.VISIBLE else View.GONE
        listWrap.visibility = if (hasAny) View.VISIBLE else View.GONE
        emptyCard.visibility = if (hasAny) View.GONE else View.VISIBLE
        bottomAdd.visibility = if (hasAny) View.VISIBLE else View.GONE
        if (!hasAny) return

        summaryText.text = buildString {
            append("등록 ").append(settings.size).append("개 · 켜짐 ").append(onCount).append("개")
            if (restCount > 0) append(" · 오늘 쉼 ").append(restCount).append("개")
        }
        renderFilters(onCount, offCount, restCount)

        listWrap.removeAllViews()
        val filtered = when (filter) {
            Filter.ALL -> settings
            Filter.ON -> settings.filter { it.enabled }
            Filter.OFF -> settings.filter { !it.enabled }
            Filter.REST -> settings.filter { it.id in restingIds }
        }
        for (s in filtered) {
            val index = settings.indexOfFirst { it.id == s.id }
            listWrap.addView(buildSettingCard(index, s, s.id in restingIds), host.lpMatch(top = 12))
        }
        if (filtered.isEmpty()) {
            listWrap.addView(host.tv("‘${filter.label}’ 조건에 맞는 정류장이 없어요", 13f, pal.dim).apply {
                setPadding(host.dp(4), host.dp(16), 0, 0)
            }, host.lpMatch())
        }
    }

    private fun renderFilters(onCount: Int, offCount: Int, restCount: Int) {
        val pal = host.pal
        filterRow.removeAllViews()
        val items = listOf(
            Filter.ALL to "전체 ${settings.size}",
            Filter.ON to "켜짐 $onCount",
            Filter.OFF to "꺼짐 $offCount",
            Filter.REST to "오늘 쉼 $restCount"
        )
        for ((i, pair) in items.withIndex()) {
            val (f, label) = pair
            val on = f == filter
            val chip = TextView(host).apply {
                text = label
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(host.dp(2), host.dp(8), host.dp(2), host.dp(8))
                isClickable = true
                isFocusable = true
                maxLines = 1
                setTextColor(if (on) pal.onPrimary else pal.text)
                if (on) setTypeface(typeface, Typeface.BOLD)
                background = host.ripple(host.rounded(if (on) pal.primary else pal.surface2, 999f))
                setOnClickListener {
                    if (filter != f) {
                        filter = f
                        render(ScheduleLogic.dateKey(Calendar.getInstance()))
                    }
                }
            }
            filterRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i < items.size - 1) marginEnd = host.dp(5)
            })
        }
    }

    // ───────── 정류장 카드 ─────────

    private fun buildSettingCard(index: Int, s: BusSetting, resting: Boolean): View {
        val pal = host.pal
        val c = host.card(radiusDp = 24f)
        // 카드를 누르면 수정 화면으로 (안쪽 버튼·스위치는 자기 터치를 먼저 받는다)
        c.background = host.ripple(host.rounded(pal.surface, 24f, pal.border))
        c.isClickable = true
        c.isFocusable = true
        c.setOnClickListener { host.openEditor(s.id) }

        // 1행: 고정 + 노선 + 켜기/끄기
        val top = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(host.pill(
            if (s.pinned) "★" else "☆",
            if (s.pinned) pal.amberSoft else pal.surface2,
            if (s.pinned) pal.amberSoftText else pal.dim,
            size = 16f, hPad = 10, vPad = 7
        ) { togglePin(s) })
        val titleCol = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(host.tv("${s.routeNm}번", 18f, if (s.enabled) pal.text else pal.dim, true))
        host.routeBadge(s.routeTypeCd)?.let { b -> titleRow.addView(b, host.lpWrap(start = 6)) }
        titleCol.addView(titleRow)
        titleCol.addView(host.tv(s.directionLabel.ifEmpty { "방향 미지정" }, 12.5f, pal.dim).apply {
            setPadding(0, host.dp(3), 0, 0)
        })
        top.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = host.dp(10)
        })
        top.addView(host.switchWidget(s.enabled) { v -> setEnabled(s, v) })
        c.addView(top)

        // 정류장 이름
        c.addView(host.tv("📍 ${s.stationName}", 14.5f, if (s.enabled) pal.text else pal.dim, true).apply {
            setPadding(0, host.dp(10), 0, 0)
        })

        // 시간대 · 기준
        val window = "🕒 ${ScheduleLogic.daySummary(s.days)} ${ScheduleLogic.formatHHmm(s.startMin)}~${ScheduleLogic.formatHHmm(s.endMin)}"
        val alertText = if (s.alertMins.isEmpty()) "알림 기준 없음"
        else s.alertMins.sortedDescending().joinToString("·") { "${it}분" } + " 전"
        c.addView(host.tv("$window  ·  $alertText", 12.5f, pal.dim).apply { setPadding(0, host.dp(5), 0, 0) })

        // 거리 안내
        host.distTo(s)?.let { d ->
            val radius = prefs.autoDisableRadiusM
            val txt: String
            val col: Int
            if (radius == 0) {
                txt = "지금 위치에서 ${host.fmtDist(d)}"
                col = pal.dim
            } else if (d <= radius) {
                txt = "지금 위치에서 ${host.fmtDist(d)} · 반경 ${host.fmtKm(radius)} 안"
                col = pal.tealSoftText
            } else {
                txt = "지금 위치에서 ${host.fmtDist(d)} · 반경 ${host.fmtKm(radius)} 밖에 있으면 알림을 쉬어요"
                col = pal.amberSoftText
            }
            c.addView(host.tv(txt, 12f, col).apply { setPadding(0, host.dp(4), 0, 0) })
        }

        // 오늘 상태 · 1회 알림 대기
        val oneOffs = OneOffLogic.forSetting(prefs.oneOffs(), s.id, System.currentTimeMillis())
        val statusParts = ArrayList<String>()
        if (resting) {
            statusParts.add(
                if (ScheduleLogic.isSkippedToday(prefs.stateOf(s.id), ScheduleLogic.dateKey(Calendar.getInstance())))
                    "오늘만 건너뜀" else "오늘 알림 꺼짐"
            )
        }
        oneOffs.minByOrNull { it.thresholdMin }?.let { statusParts.add("🔔 1회 알림 대기 · ${it.thresholdMin}분 전") }
        if (statusParts.isNotEmpty()) {
            val statusTv = host.tv(statusParts.joinToString(" · "), 12.5f, pal.amberSoftText, true).apply {
                setPadding(host.dp(10), host.dp(7), host.dp(10), host.dp(7))
                background = host.rounded(pal.amberSoft, 12f)
            }
            c.addView(statusTv, host.lpMatch(top = 8))
        }

        // 실시간 노선도·지도 (정류장 카드를 눌러 수정하는 동작은 그대로 둔다)
        val rowMap = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, host.dp(12), 0, 0)
        }
        rowMap.addView(host.pill("🗺 실시간 노선도 · 지금 버스 위치", pal.tealSoft, pal.tealSoftText, size = 13f, hPad = 10, vPad = 10) {
            host.openRouteMap(s)
        }, host.lpWeight(1f))
        c.addView(rowMap)

        // 빠른 동작: 1회 알림 · 오늘만 건너뛰기
        val rowA = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, host.dp(8), 0, 0)
        }
        rowA.addView(host.pill("🔔 지금 1회 알림", pal.primarySoft, pal.primarySoftText, size = 13f, hPad = 10, vPad = 10) {
            showOneOffDialog(s)
        }, host.lpWeight(1f))
        rowA.addView(host.pill(
            if (resting) "↺ 오늘 다시 켜기" else "⏭ 오늘만 건너뛰기",
            if (resting) pal.amberSoft else pal.surface2,
            if (resting) pal.amberSoftText else pal.text,
            size = 13f, hPad = 10, vPad = 10
        ) { toggleRestToday(s) }, host.lpWeight(1f, start = 8))
        c.addView(rowA)

        // 관리: 수정 · 복제 · 삭제 · 순서
        val rowB = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, host.dp(8), 0, 0)
        }
        rowB.addView(host.pill("수정", pal.surface2, pal.text, size = 13f, hPad = 8, vPad = 9) { host.openEditor(s.id) }, host.lpWeight(1f))
        rowB.addView(host.pill("복제", pal.surface2, pal.text, size = 13f, hPad = 8, vPad = 9) { duplicate(s) }, host.lpWeight(1f, start = 6))
        rowB.addView(host.pill("삭제", pal.surface2, pal.coralSoftText, size = 13f, hPad = 8, vPad = 9) { confirmDelete(s) }, host.lpWeight(1f, start = 6))
        rowB.addView(host.pill(
            "▲",
            if (index > 0) pal.surface2 else pal.surface3,
            if (index > 0) pal.text else pal.dim,
            size = 12f, hPad = 9, vPad = 9
        ) { if (index > 0) move(s, -1) }, host.lpWrap(start = 6))
        rowB.addView(host.pill(
            "▼",
            if (index < settings.size - 1) pal.surface2 else pal.surface3,
            if (index < settings.size - 1) pal.text else pal.dim,
            size = 12f, hPad = 9, vPad = 9
        ) { if (index < settings.size - 1) move(s, 1) }, host.lpWrap(start = 6))
        c.addView(rowB)
        return c
    }

    // ───────── 동작 ─────────

    private fun applyChange(list: List<BusSetting>) {
        prefs.saveSettings(list)
        refresh(force = true)
        host.onSettingsChanged()
        // 켜기/끄기·고정·복제·순서 변경을 위젯에 바로 반영한다 (W5)
        WidgetUpdater.notifySettingsChanged(host.applicationContext)
        GeofenceManager.sync(host.applicationContext)
        AlertWorker.armNextWindow(host.applicationContext)
    }

    private fun setEnabled(s: BusSetting, v: Boolean) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = list[i].copy(enabled = v)
        applyChange(list)
    }

    private fun togglePin(s: BusSetting) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        if (i >= 0) list[i] = list[i].copy(pinned = !list[i].pinned)
        applyChange(list)
    }

    private fun toggleRestToday(s: BusSetting) {
        val today = ScheduleLogic.dateKey(Calendar.getInstance())
        val st = prefs.stateOf(s.id)
        if (ScheduleLogic.isRestingToday(st, today)) {
            ScheduleLogic.clearToday(st, today)
            Toast.makeText(host, "${s.routeNm}번 오늘 알림을 다시 켰어요", Toast.LENGTH_SHORT).show()
        } else {
            ScheduleLogic.setSkipToday(st, today, true)
            Toast.makeText(host, "${s.routeNm}번은 내일 다시 켜져요", Toast.LENGTH_SHORT).show()
        }
        prefs.putState(s.id, st)
        refresh(force = true)
        host.onSettingsChanged()
        AlertWorker.armNextWindow(host.applicationContext)
        // 오늘 쉼(restingIds)이 바뀌면 그 정류장의 지오펜스를 즉시 빼거나 다시 올린다
        GeofenceManager.sync(host.applicationContext)
    }

    private fun duplicate(s: BusSetting) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        val copy = s.copy(id = BusSetting.newId(), pinned = false)
        if (i >= 0) list.add(i + 1, copy) else list.add(copy)
        Toast.makeText(host, "${s.routeNm}번 설정을 복제했어요", Toast.LENGTH_SHORT).show()
        applyChange(list)
    }

    private fun move(s: BusSetting, dir: Int) {
        val list = prefs.loadSettings()
        val i = list.indexOfFirst { it.id == s.id }
        val j = i + dir
        if (i < 0 || j < 0 || j >= list.size) return
        val tmp = list[i]
        list[i] = list[j]
        list[j] = tmp
        applyChange(list)
    }

    private fun confirmDelete(s: BusSetting) {
        MaterialAlertDialogBuilder(host)
            .setTitle("정류장 삭제")
            .setMessage("${s.routeNm}번 · ${s.stationName} 설정을 지울까요?")
            .setPositiveButton("삭제") { _, _ ->
                val list = prefs.loadSettings()
                list.removeAll { it.id == s.id }
                prefs.saveSettings(list)
                prefs.updateOneOffs { list -> list.filter { it.settingId != s.id } }
                prefs.removeState(s.id)
                refresh(force = true)
                host.onSettingsChanged()
                WidgetUpdater.notifySettingsChanged(host.applicationContext)
                GeofenceManager.sync(host.applicationContext)
                AlertWorker.armNextWindow(host.applicationContext)
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showOneOffDialog(s: BusSetting) {
        val labels = OneOffLogic.CHOICES.map { "${it}분 전에 알림" }.toTypedArray()
        MaterialAlertDialogBuilder(host)
            .setTitle("🔔 지금 1회 알림")
            .setMessage("${s.routeNm}번 버스가 고른 시간 안에 오면 한 번만 알려드려요. (${OneOffLogic.TTL_MS / 60000}분 동안 유효)")
            .setItems(labels) { _, which ->
                val th = OneOffLogic.CHOICES[which]
                prefs.addOneOff(OneOffLogic.create(s.id, th, System.currentTimeMillis()))
                AlertWorker.runNow(host)
                Toast.makeText(host, "${s.routeNm}번 ${th}분 전에 한 번 알려드릴게요", Toast.LENGTH_SHORT).show()
                refresh(force = true)
            }
            .setNegativeButton("취소", null)
            .show()
    }
}
