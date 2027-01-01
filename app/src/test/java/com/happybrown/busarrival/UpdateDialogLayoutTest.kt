package com.happybrown.busarrival

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v0.11.1 업데이트 창 "점프" 수정 검증.
 * - 창 너비: 화면 - 좌우 여백 합(edgePx), 최대 440dp 상한, 어떤 경우에도 1px 이상.
 * - 인셋 패딩: 셋업 전(현재 값 없음)엔 계산값을 적용하고, 값이 같으면 null(재패딩 없음),
 *   시스템 바가 바뀌어 값이 다를 때만 새 값을 돌려준다.
 */
class UpdateDialogLayoutTest {

    @Test fun widthIsScreenMinusEdgeWhenNarrowerThanMax() {
        // 1080px 화면(density 3): 1080 - 96 = 984, 440dp=1320 상한 안
        assertEquals(984, UpdateDialogLayout.dialogWidthPx(1080, 1320, 96))
    }

    @Test fun widthIsCappedAtMaxOnLargeScreens() {
        // 1600px 화면(density 2): 1600 - 64 = 1536 > 440dp=880 → 880
        assertEquals(880, UpdateDialogLayout.dialogWidthPx(1600, 880, 64))
    }

    @Test fun widthNeverDropsToZeroOnTinyScreenReport() {
        assertEquals(1, UpdateDialogLayout.dialogWidthPx(20, 880, 96))
        assertEquals(1, UpdateDialogLayout.dialogWidthPx(0, 880, 96))
    }

    @Test fun firstInsetAlwaysReturnsPadding() {
        val first = UpdateDialogLayout.insetPaddingOrNull(null, 0, 72, 0, 48)
        assertNotNull(first)
        assertArrayEquals(intArrayOf(0, 72, 0, 48), first)
    }

    @Test fun sameInsetReturnsNullSoNoRepaddingHappens() {
        val applied = intArrayOf(0, 72, 0, 48)
        assertNull(UpdateDialogLayout.insetPaddingOrNull(applied.copyOf(), 0, 72, 0, 48))
    }

    @Test fun changedInsetReturnsNewPadding() {
        val applied = intArrayOf(0, 72, 0, 48)
        // 내비게이션 바가 사라진 경우(아래 0)
        val next = UpdateDialogLayout.insetPaddingOrNull(applied.copyOf(), 0, 72, 0, 0)
        assertNotNull(next)
        assertArrayEquals(intArrayOf(0, 72, 0, 0), next)
        // 가로 회전 등으로 좌우 컷아웃이 생긴 경우
        val rotated = UpdateDialogLayout.insetPaddingOrNull(next, 44, 72, 44, 48)
        assertArrayEquals(intArrayOf(44, 72, 44, 48), rotated)
    }

    @Test fun appliedArrayIsNotMutatedByHelper() {
        val applied = intArrayOf(0, 72, 0, 48)
        val next = UpdateDialogLayout.insetPaddingOrNull(applied, 0, 24, 0, 48)
        assertArrayEquals(intArrayOf(0, 72, 0, 48), applied)
        assertArrayEquals(intArrayOf(0, 24, 0, 48), next)
    }
}
