package org.chessnok.cli

import org.chessnok.model.DownloadTask
import java.nio.file.Path

data class CliArgs(
    val url: String,
    val destination: Path,
    val parallelism: Int?,
    val chunkSize: Long?,
    val verbose: Boolean,
) {
    fun toTask(): DownloadTask = DownloadTask(url, destination, parallelism, chunkSize)

    companion object {
        const val USAGE =
            "Usage: downloader [-v|--verbose] [-w|--workers <N>] [-c|--chunk-size <bytes>] <url> <destination>"

        private val VERBOSE_FLAGS = setOf("-v", "--verbose")
        private val WORKERS_FLAGS = setOf("-w", "--workers")
        private val CHUNK_FLAGS = setOf("-c", "--chunk-size")

        fun parse(args: Array<String>): CliArgs {
            var verbose = false
            var parallelism: Int? = null
            var chunkSize: Long? = null
            val positional = mutableListOf<String>()
            var i = 0
            while (i < args.size) {
                val a = args[i]
                when (a) {
                    in VERBOSE_FLAGS -> {
                        verbose = true
                        i += 1
                    }

                    in WORKERS_FLAGS -> {
                        val v =
                            args.getOrNull(i + 1)
                                ?: throw IllegalArgumentException("Missing value for $a")
                        val n =
                            v.toIntOrNull()
                                ?: throw IllegalArgumentException("Invalid parallelism: $v")
                        require(n > 0) { "parallelism must be positive: $n" }
                        parallelism = n
                        i += 2
                    }

                    in CHUNK_FLAGS -> {
                        val v =
                            args.getOrNull(i + 1)
                                ?: throw IllegalArgumentException("Missing value for $a")
                        val n =
                            v.toLongOrNull()
                                ?: throw IllegalArgumentException("Invalid chunkSize: $v")
                        require(n > 0) { "chunkSize must be positive: $n" }
                        chunkSize = n
                        i += 2
                    }

                    else -> {
                        positional += a
                        i += 1
                    }
                }
            }
            require(positional.size == 2) { USAGE }
            return CliArgs(
                url = positional[0],
                destination = Path.of(positional[1]),
                parallelism = parallelism,
                chunkSize = chunkSize,
                verbose = verbose,
            )
        }
    }
}
