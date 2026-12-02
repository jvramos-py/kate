package dev.notnull

import dev.notnull.config.Config

/** Logs da Kate. Mensagens detalhadas só aparecem com `verbose` ou `KATE_VERBOSE=true`. */
object KateLog {
    @Volatile
    var verbose: Boolean = false

    fun configure(args: Array<String>) {
        verbose =
            Config.verbose ||
            args.any { it.equals("verbose", ignoreCase = true) || it == "--verbose" }
        System.setProperty("KATE_LOG_LEVEL", if (verbose) "INFO" else "WARN")
    }

    inline fun debug(message: () -> String) {
        if (verbose) println("[DEBUG] ${message()}")
    }

    inline fun info(message: () -> String) {
        println(message())
    }

    inline fun warn(message: () -> String) {
        println(message())
    }

    inline fun error(
        throwable: Throwable? = null,
        message: () -> String,
    ) {
        println(message())
        if (verbose && throwable != null) throwable.printStackTrace()
    }
}
