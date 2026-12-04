package com.mcpackbuilder.ui.agent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mcpackbuilder.AppContainer
import com.mcpackbuilder.data.agent.AiAgentClient
import com.mcpackbuilder.data.agent.ChatTurn
import com.mcpackbuilder.data.parser.McpedlRepository
import com.mcpackbuilder.domain.model.CatalogSort
import com.mcpackbuilder.domain.model.ModCategory
import com.mcpackbuilder.domain.model.ModEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMessage(val text: String, val isUser: Boolean, val timestamp: Long = System.currentTimeMillis())

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isTyping: Boolean = false,
    val agentEnabled: Boolean = false,
    val error: String? = null
)

class ChatViewModel(private val container: AppContainer) : ViewModel() {
    private val aiClient = AiAgentClient(container.app)
    private val catalog = McpedlRepository(container.parser, container.fetcher)
    private var found = emptyList<ModEntry>()
    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    init {
        val cfg = aiClient.loadConfig()
        val ready = cfg.enabled && cfg.baseUrl.isNotBlank() && cfg.model.isNotBlank()
        _state.update { it.copy(agentEnabled = ready) }
        addMessage(
            (if (ready) "AI-ассистент подключён." else "Модель не подключена.") + " Для поиска напишите «найди dragons», затем «добавь 1».",
            false
        )
    }

    fun refreshStatus() {
        val cfg = aiClient.loadConfig()
        _state.update { it.copy(agentEnabled = cfg.enabled && cfg.baseUrl.isNotBlank() && cfg.model.isNotBlank()) }
    }

    fun sendMessage(text: String) {
        if (text.isBlank() || _state.value.isTyping) return
        addMessage(text, true)
        _state.update { it.copy(isTyping = true, error = null) }

        viewModelScope.launch {
            val search = Regex("(?i)^(?:найди|поищи|поиск|/search)\\s+(.+)$").matchEntire(text.trim())
            val add = Regex("(?i)^(?:добавь|добавить|/add)\\s+(\\d+)$").matchEntire(text.trim())
            if (search != null || add != null) {
                try {
                    if (search != null) {
                        found = emptyList()
                        val query = search.groupValues[1].trim().take(100)
                        require(query.length >= 3) { "Введите хотя бы три символа для поиска" }
                        found = catalog.catalog(query, ModCategory.MODS, 1, CatalogSort.WEEK).items.distinctBy { it.pageUrl }.take(5)
                        addMessage(if (found.isEmpty()) "В каталоге ничего не найдено." else found.mapIndexed { i, mod -> "${i + 1}. ${mod.title}" }.joinToString("\n") + "\nЧтобы добавить мод, напишите «добавь» и его номер.", false)
                    } else {
                        val mod = add!!.groupValues[1].toIntOrNull()?.let { found.getOrNull(it - 1) }
                        addMessage(when { mod == null -> "Нет такого номера в последнем поиске."
                            container.selection.add(mod) -> "Добавлен в сборку: ${mod.title}"
                            else -> "Уже в сборке: ${mod.title}" }, false)
                    }
                } catch (e: Exception) { addMessage(e.message ?: "Ошибка каталога", false) }
                finally { _state.update { it.copy(isTyping = false) } }
                return@launch
            }
            val cfg = aiClient.loadConfig()
            if (!cfg.enabled || cfg.baseUrl.isBlank() || cfg.model.isBlank()) {
                addMessage(localAnswer(text), false)
                _state.update { it.copy(isTyping = false) }
                return@launch
            }
            try {
                val history = _state.value.messages
                    .dropLast(1)
                    .map { ChatTurn(if (it.isUser) "user" else "assistant", it.text) }
                val context = buildContext()
                val result = aiClient.chat(text, history, context)
                addMessage(result.message ?: "Не удалось получить ответ", false)
                if (!result.success) {
                    _state.update { it.copy(error = result.message) }
                }
            } catch (e: Exception) {
                addMessage("Ошибка: ${e.message ?: "неизвестно"}", false)
            } finally {
                _state.update { it.copy(isTyping = false) }
            }
        }
    }

    private fun localAnswer(text: String): String {
        val mods = runCatching { container.selection.mods.value }.getOrDefault(emptyList())
        val q = text.lowercase()
        return when {
            q.contains("конфликт") || q.contains("conflict") ->
                "Чтобы разобрать конфликты: 1) Откройте «Сборка» — при перезаписи файла побеждает мод, который выше в списке. 2) Поднимите приоритет нужного мода стрелками. 3) Реестры (textures/*.json, sounds/*.json) объединяются автоматически. 4) Script API собирается из scripts/ каждого пака."
            q.contains("собра") || q.contains("build") || q.contains("bp") || q.contains("rp") ->
                "Сборка: добавьте моды, скачайте их, задайте имя и формат (.mcaddon/.mcpack) и нажмите «Собрать». Приложение разделит Behavior/Resource Packs, сольёт реестры и упакует архив."
            q.contains("подбер") || q.contains("порекоменд") || q.contains("совет") || q.contains("рекоменд") ->
                "Начните с категории «Моды» → «Подобрать» (топ недели). Для выживания хорошо сочетаются реалистичные текстуры + оптимизация + аддоны из тега «Выживание». Подключите AI-агент в Настройках для персональных советов."
            mods.isNotEmpty() ->
                "В вашей сборке ${mods.size} мод(ов): ${mods.joinToString { it.title }}. Подключите AI-агент в Настройках → AI Агент для детального анализа."
            else ->
                "Я в офлайн-режиме: подскажу по сборке и конфликтам. Для полных ответов подключите AI-агент в Настройках → AI Агент (OpenAI/OpenRouter/Groq/DeepSeek/Ollama)."
        }
    }

    private fun buildContext(): String {
        val cfg = aiClient.loadConfig()
        val mods = runCatching { container.selection.mods.value }.getOrDefault(emptyList())
        return buildString {
            appendLine("Провайдер: ${cfg.provider}, модель: ${cfg.model}.")
            appendLine("Модов в текущей сборке: ${mods.size}.")
            mods.take(40).forEachIndexed { index, mod -> appendLine("Приоритет ${index + 1}: ${mod.title.take(100)}, версия ${mod.version ?: "неизвестна"}, скачан: ${mod.isDownloaded}") }
            found.forEachIndexed { index, mod -> appendLine("Результат ${index + 1}: ${mod.title.take(100)} (${mod.category.orEmpty()}, ${mod.version.orEmpty()})") }
            appendLine("Пользователь может выполнить команды «найди <запрос>» и «добавь <номер>». Не заявляй о выполнении действий от своего имени.")
            appendLine("Возможности: авто-скачивание ${if (cfg.autoDownload) "вкл" else "выкл"}, авто-фикс ${if (cfg.autoFix) "вкл" else "выкл"}, рекомендации ${if (cfg.recommend) "вкл" else "выкл"}.")
        }
    }

    fun clearChat() {
        found = emptyList()
        _state.update { it.copy(messages = emptyList()) }
        addMessage("История очищена. Чем помочь?", false)
    }

    private fun addMessage(text: String, isUser: Boolean) {
        _state.update { it.copy(messages = it.messages + ChatMessage(text, isUser)) }
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { ChatViewModel(container) }
        }
    }
}
