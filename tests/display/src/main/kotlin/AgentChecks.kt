import app.momiji.tv.agent.AgentCommand
import app.momiji.tv.agent.AgentConversation

fun agentChecks(test: (String, () -> Unit) -> Unit) {
    test("exact_remote_commands_bypass_cloud_with_or_without_a_key") {
        val phrases = mapOf("  ПАУЗА! " to "pause", "поставь   на паузу." to "pause", "Продолжай" to "play",
            "назад" to "back", "домой" to "home", "Громче." to "volume_up", "тише" to "volume_down",
            "выключи звук" to "silence", "Включи звук" to "unmute", "перемотай вперёд" to "forward",
            "перемотай назад" to "rewind", "следующий трек" to "next", "предыдущее видео" to "previous",
            "вверх" to "up", "вниз" to "down", "влево" to "left", "вправо" to "right", "Окей" to "ok")
        for ((phrase, key) in phrases) for (configured in listOf(true, false)) {
            check(AgentCommand.route(phrase, configured, true) == AgentCommand.Button(key)) { phrase }
        }
    }
    test("partial_matches_and_negations_are_not_local_button_presses") {
        for (phrase in listOf("не ставь на паузу", "найди назад в будущее", "тише на 7",
            "включи звук и открой главную", "пауза и назад", "что сейчас на экране?")) {
            check(AgentCommand.route(phrase, false, true) == AgentCommand.MissingKey)
            check(AgentCommand.route(phrase, true, true) == AgentCommand.Cloud(true))
            check(AgentCommand.route(phrase, true, false) == AgentCommand.Cloud(false))
        }
        check(AgentCommand.route("   ", true, true) == AgentCommand.MissingKey)
    }
    test("removing_a_key_forgets_history_and_rejects_late_replies") {
        val conversation = AgentConversation()
        for (n in 1..5) conversation.remember(conversation.next(), n.toString(), "ответ $n")
        check(conversation.snapshot().map { it.first } == listOf("3","4","5"))
        val old = conversation.next()
        conversation.clear()
        check(!conversation.isCurrent(old) && conversation.snapshot().isEmpty())
        conversation.remember(old, "запоздалый запрос", "прошлый ответ")
        check(conversation.snapshot().isEmpty())
        val current = conversation.next()
        conversation.remember(current, "другой запрос", "новый ответ")
        check(conversation.snapshot() == listOf("другой запрос" to "новый ответ"))
    }
}
