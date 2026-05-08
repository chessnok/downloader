package org.chessnok.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DownloadPlannerTest {
    private companion object {
        const val MB = 1024L * 1024L
    }

    @Test
    fun `tiny file gets one worker`() {
        val plan = DownloadPlanner.plan(contentLength = 1L * MB)
        assertEquals(1, plan.workers)
        assertTrue(plan.chunkSize >= DownloadPlanner.MIN_CHUNK_SIZE)
    }

    @Test
    fun `small file gets two workers`() {
        val plan = DownloadPlanner.plan(contentLength = 20L * MB)
        assertEquals(2, plan.workers)
    }

    @Test
    fun `medium file gets four workers`() {
        val plan = DownloadPlanner.plan(contentLength = 100L * MB)
        assertEquals(4, plan.workers)
    }

    @Test
    fun `large file gets six workers`() {
        val plan = DownloadPlanner.plan(contentLength = 500L * MB)
        assertEquals(6, plan.workers)
    }

    @Test
    fun `huge file caps at MAX_WORKERS`() {
        val plan = DownloadPlanner.plan(contentLength = 4L * 1024 * MB)
        assertEquals(DownloadPlanner.MAX_WORKERS, plan.workers)
    }

    @Test
    fun `chunk size honors minimum`() {
        // 1MB / (1 worker * 3) ~ 341KB; must clamp up to MIN_CHUNK_SIZE.
        val plan = DownloadPlanner.plan(contentLength = 1L * MB)
        assertEquals(DownloadPlanner.MIN_CHUNK_SIZE, plan.chunkSize)
    }

    @Test
    fun `chunk size targets at least three chunks per worker on big files`() {
        val size = 2L * 1024 * MB // 2 GB
        val plan = DownloadPlanner.plan(contentLength = size)
        val totalChunks = (size + plan.chunkSize - 1) / plan.chunkSize
        assertTrue(
            totalChunks >= plan.workers * 3,
            "expected >= ${plan.workers * 3} chunks, got $totalChunks (chunkSize=${plan.chunkSize})",
        )
    }

    @Test
    fun `requested workers override heuristic`() {
        val plan = DownloadPlanner.plan(contentLength = 1L * MB, requestedWorkers = 4)
        assertEquals(4, plan.workers)
    }

    @Test
    fun `requested chunk size overrides heuristic`() {
        val plan = DownloadPlanner.plan(contentLength = 100L * MB, requestedChunkSize = 1024L)
        assertEquals(1024L, plan.chunkSize)
    }

    @Test
    fun `requested workers still capped at MAX_WORKERS`() {
        val plan = DownloadPlanner.plan(contentLength = 1L * 1024 * MB, requestedWorkers = 100)
        assertEquals(DownloadPlanner.MAX_WORKERS, plan.workers)
    }

    @Test
    fun `zero content length returns safe defaults`() {
        val plan = DownloadPlanner.plan(contentLength = 0L)
        assertEquals(1, plan.workers)
        assertEquals(DownloadPlanner.MIN_CHUNK_SIZE, plan.chunkSize)
    }

    @Test
    fun `negative content length rejected`() {
        assertFailsWith<IllegalArgumentException> {
            DownloadPlanner.plan(contentLength = -1L)
        }
    }
}
