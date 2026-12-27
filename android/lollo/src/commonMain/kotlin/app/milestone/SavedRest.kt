package app.milestone

/**
 * The running rest on disk, for a process that starts while it runs: a new start of the
 * app shows it again ([RestAlarm.start]), and Android's rest-end alarm names the next set
 * from it. [nextExercise] is null until the loop reports its next set, "" once it
 * reported none; [nextDetail] is that set's line. [dismissed]: the user swiped the
 * countdown away.
 */
internal class SavedRest(val run: RestRun, val nextExercise: String?, val nextDetail: String?, val dismissed: Boolean) {
    val next: RestNextSet? get() = nextExercise?.takeIf { it.isNotEmpty() }?.let { RestNextSet(it, nextDetail) }

    companion object {
        private const val KEY_START = "start_millis"
        private const val KEY_END = "end_millis"
        private const val KEY_EXERCISE = "exercise"
        private const val KEY_NEXT_EXERCISE = "next_exercise"
        private const val KEY_NEXT_DETAIL = "next_detail"
        private const val KEY_DISMISSED = "dismissed"

        private fun store(ctx: PlatformContext) = ctx.keyValueStore(AppFileNames.REST_STORE)

        fun read(ctx: PlatformContext): SavedRest? {
            val s = store(ctx)
            if (KEY_START !in s) return null
            // A rest an older build saved has no end: it only names the alert.
            val start = s.getLong(KEY_START, 0L)
            return SavedRest(
                RestRun(start, s.getLong(KEY_END, start), s.getString(KEY_EXERCISE, null).orEmpty()),
                s.getString(KEY_NEXT_EXERCISE, null),
                s.getString(KEY_NEXT_DETAIL, null),
                s.getBoolean(KEY_DISMISSED, false),
            )
        }

        fun write(ctx: PlatformContext, run: RestRun) = store(ctx).edit {
            putLong(KEY_START, run.startMillis)
            putLong(KEY_END, run.endAtMillis)
            putString(KEY_EXERCISE, run.exercise)
        }

        fun writeNext(ctx: PlatformContext, next: RestNextSet?) = store(ctx).edit {
            putString(KEY_NEXT_EXERCISE, next?.exercise.orEmpty())
            putString(KEY_NEXT_DETAIL, next?.detail)
        }

        fun writeDismissed(ctx: PlatformContext) = store(ctx).edit { putBoolean(KEY_DISMISSED, true) }

        fun clear(ctx: PlatformContext) = store(ctx).edit {
            listOf(KEY_START, KEY_END, KEY_EXERCISE, KEY_NEXT_EXERCISE, KEY_NEXT_DETAIL, KEY_DISMISSED).forEach(::remove)
        }
    }
}
