package app.momiji.tv.agent

/** Only a complete button command can be handled locally. Search terms and negations
 * must not turn into button presses merely because they contain a matching word. */
sealed interface AgentCommand {
    data class Button(val key: String) : AgentCommand
    data class Cloud(val screenshots: Boolean) : AgentCommand
    object MissingKey : AgentCommand

    companion object {
        private val space = Regex("\\s+")
        fun route(text: String, hasKey: Boolean, screenshots: Boolean): AgentCommand {
            val command = text.trim().lowercase().replace('ё','е').trimEnd('.', '!', '?', '…')
                .trimEnd().replace(space, " ")
            val key = when (command) {
                "пауза", "на паузу", "поставь на паузу", "поставь видео на паузу" -> "pause"
                "продолжай", "продолжи", "продолжить", "воспроизвести", "сними с паузы", "продолжи воспроизведение" -> "play"
                "стоп", "останови видео", "останови воспроизведение" -> "stop"
                "назад", "вернись назад", "нажми назад" -> "back"
                "домой", "на главный экран", "главный экран" -> "home"
                "громче", "погромче", "сделай громче", "сделай погромче", "прибавь громкость" -> "volume_up"
                "тише", "потише", "сделай тише", "сделай потише", "убавь громкость" -> "volume_down"
                "выключи звук", "отключи звук", "без звука" -> "silence"
                "включи звук", "верни звук" -> "unmute"
                "перемотай вперед", "перемотка вперед" -> "forward"
                "перемотай назад", "перемотка назад" -> "rewind"
                "следующее видео", "следующий трек" -> "next"
                "предыдущее видео", "предыдущий трек" -> "previous"
                "вверх", "нажми вверх" -> "up"
                "вниз", "нажми вниз" -> "down"
                "влево", "нажми влево" -> "left"
                "вправо", "нажми вправо" -> "right"
                "ок", "окей", "нажми ок", "нажми окей", "ok" -> "ok"
                else -> null
            }
            return when {
                key != null -> Button(key)
                hasKey && command.isNotBlank() -> Cloud(screenshots)
                else -> MissingKey
            }
        }
    }
}

/** In-memory only. A late result cannot repopulate the conversation after a reset. */
class AgentConversation {
    private val entries = ArrayDeque<Pair<String, String>>()
    @Volatile private var generation = 0

    @Synchronized fun next(): Int = ++generation
    fun isCurrent(ticket: Int) = ticket == generation
    @Synchronized fun snapshot(): List<Pair<String, String>> = entries.toList()
    @Synchronized fun remember(ticket: Int, command: String, answer: String) {
        if (!isCurrent(ticket)) return
        entries.addLast(command to answer)
        while (entries.size > 3) entries.removeFirst()
    }
    @Synchronized fun clear() {
        generation++
        entries.clear()
    }
}
