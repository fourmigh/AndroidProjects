package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompletionDetectorTest {

    @Test
    fun detectsCompletedTaskProgress() {
        val status = CompletionDetector.detectTexts(
            listOf("连续打卡白拿好礼", "今日任务 4/4", "看视频", "已完成", "已完成")
        )
        assertTrue(status.allDone)
        assertTrue(status.message.contains("4/4"))
    }

    @Test
    fun parsesOnlyTaskHeaderProgress() {
        val texts = listOf("今日打卡任务 3/5", "观看广告（9/10", "观看热门内容（0/5")
        val elements = texts.mapIndexed { index, text ->
            ScreenElement(text, Bounds(0, index * 100, 500, index * 100 + 50))
        }
        assertEquals(3 to 5, CompletionDetector.parseProgress(elements))
    }

    @Test
    fun parsesProgressSplitIntoSeparateAccessibilityNodes() {
        val elements = listOf(
            ScreenElement("今日打卡任务", Bounds(61, 845, 351, 919)),
            ScreenElement("5/5", Bounds(370, 854, 451, 919), fromAccessibility = true)
        )
        assertEquals(5 to 5, CompletionDetector.parseProgress(elements))
        assertTrue(CompletionDetector.detect(elements).allDone)
    }

    @Test
    fun splitPartialProgressIsNotCompleted() {
        val elements = listOf(
            ScreenElement("今日打卡任务", Bounds(61, 845, 351, 919)),
            ScreenElement("2/5", Bounds(370, 854, 451, 919), fromAccessibility = true)
        )
        assertEquals(2 to 5, CompletionDetector.parseProgress(elements))
        assertFalse(CompletionDetector.detect(elements).allDone)
    }

    @Test
    fun detectsExplicitCompletionText() {
        val status = CompletionDetector.detectTexts(listOf("今日已打卡", "明天再来"))
        assertTrue(status.allDone)
        assertEquals("今日打卡任务已全部完成", status.message)
    }

    @Test
    fun bareProgressWithDoneButtonsIsCompleted() {
        val status = CompletionDetector.detectTexts(
            listOf("4/4", "看视频", "已完成", "看广告", "已完成")
        )
        assertTrue(status.allDone)
    }

    @Test
    fun partialProgressIsNotCompleted() {
        val status = CompletionDetector.detectTexts(
            listOf("今日任务 3/4", "看视频", "已完成", "去完成")
        )
        assertFalse(status.allDone)
    }

    @Test
    fun consecutiveDayProgressWithoutTaskCueIsNotCompleted() {
        val status = CompletionDetector.detectTexts(
            listOf("已连续打卡 7/7 天", "看视频", "已完成", "去完成")
        )
        assertFalse(status.allDone)
    }

    @Test
    fun unrelatedProgressIsNotCompleted() {
        val status = CompletionDetector.detectTexts(listOf("观看进度 4/4"))
        assertFalse(status.allDone)
    }
}
