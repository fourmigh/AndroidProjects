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
