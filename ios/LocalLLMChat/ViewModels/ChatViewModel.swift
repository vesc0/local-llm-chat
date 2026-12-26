import Foundation
import SwiftUI
import os

@MainActor
final class ChatViewModel: ObservableObject {
    @Published private(set) var conversations: [Conversation]
    @Published private(set) var generatingConversationIds: Set<String> = []
    @Published private(set) var pendingAttachments: [Attachment] = []
    @Published var activeConversationId: String?
    @Published var toolOptions = ToolOptions()
    @Published var settings: AppSettings {
        didSet { scheduleSettingsSave(changedFrom: oldValue) }
    }

    private let store: any ConversationStoring
    private let makeService: @Sendable (AppSettings) throws -> any ChatService
    private var tasks: [String: Task<Void, Never>] = [:]
    private var settingsSaveTask: Task<Void, Never>?

    init(
        store: any ConversationStoring = FileStore.shared,
        makeService: @escaping @Sendable (AppSettings) throws -> any ChatService = makeChatService
    ) {
        self.store = store
        self.makeService = makeService
        self.settings = store.loadSettings()
        self.conversations = store.loadConversations().sorted { $0.updatedAt > $1.updatedAt }
    }

    var activeConversation: Conversation? {
        conversations.first { $0.id == activeConversationId }
    }

    var isGenerating: Bool {
        activeConversationId.map(generatingConversationIds.contains) ?? false
    }

    // MARK: - Conversations

    func createConversation() {
        if let emptyIndex = conversations.firstIndex(where: { $0.messages.isEmpty }) {
            conversations[emptyIndex].updatedAt = Date()
            activeConversationId = conversations[emptyIndex].id
            persist()
            return
        }
        let conversation = Conversation(title: "New Chat", messages: [], model: settings.activeModelName ?? "")
        conversations.insert(conversation, at: 0)
        activeConversationId = conversation.id
        persist()
    }

    func deleteConversation(id: String) {
        guard let index = conversations.firstIndex(where: { $0.id == id }) else { return }
        tasks.removeValue(forKey: id)?.cancel()
        generatingConversationIds.remove(id)

        let orphaned = conversations.remove(at: index).attachmentFilenames
        Task { await AttachmentStore.shared.delete(filenames: orphaned) }

        if activeConversationId == id { activeConversationId = conversations.first?.id }
        persist()
    }

    func renameConversation(id: String, to title: String) {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let index = conversations.firstIndex(where: { $0.id == id }) else { return }
        conversations[index].title = trimmed
        persist()
    }

    // MARK: - Attachments

    func attachImage(data: Data) async {
        guard let filename = await AttachmentStore.shared.saveImage(data: data) else { return }
        pendingAttachments.append(Attachment(type: .image, filename: filename))
    }

    func attachDocument(url: URL) async {
        let displayName = url.lastPathComponent
        let extracted = await Task.detached(priority: .userInitiated) {
            DocumentExtractor.text(from: url)
        }.value
        guard let extracted else { return }
        let type: AttachmentType = url.pathExtension.lowercased() == "pdf" ? .pdf : .text
        pendingAttachments.append(Attachment(type: type, displayName: displayName, extractedText: extracted))
    }

    func removePendingAttachment(id: String) {
        guard let index = pendingAttachments.firstIndex(where: { $0.id == id }) else { return }
        let removed = pendingAttachments.remove(at: index)
        if removed.type == .image, let filename = removed.filename {
            Task { await AttachmentStore.shared.delete(filenames: [filename]) }
        }
    }

    func deleteDocumentAttachment(conversationId: String, messageId: String, attachmentId: String) {
        guard let cIdx = conversations.firstIndex(where: { $0.id == conversationId }),
              let mIdx = conversations[cIdx].messages.firstIndex(where: { $0.id == messageId }),
              var list = conversations[cIdx].messages[mIdx].attachments
        else { return }
        list.removeAll { $0.id == attachmentId }
        conversations[cIdx].messages[mIdx].attachments = list.isEmpty ? nil : list
        persist()
    }

    // MARK: - Sending

    func send(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty || !pendingAttachments.isEmpty else { return }

        if activeConversationId == nil { createConversation() }
        guard let conversationId = activeConversationId,
              let index = conversations.firstIndex(where: { $0.id == conversationId })
        else { return }

        let attachments = pendingAttachments
        pendingAttachments = []

        conversations[index].messages.append(Message(
            role: .user,
            content: trimmed,
            attachments: attachments.isEmpty ? nil : attachments
        ))
        conversations[index].updatedAt = Date()
        if let activeModel = settings.activeModelName {
            conversations[index].model = activeModel
        }

        let isFirstExchange = conversations[index].messages.count == 1
        if isFirstExchange {
            let fallback = trimmed.isEmpty ? (attachments.first?.label ?? "New Chat") : trimmed
            conversations[index].title = Self.provisionalTitle(fallback)
        }

        let assistant = Message(role: .assistant, content: "", isStreaming: true)
        let options = toolOptions
        let history = Self.prepareHistory(conversations[index].messages, settings: settings, options: options)
        conversations[index].messages.append(assistant)

        generatingConversationIds.insert(conversationId)
        persist()

        tasks[conversationId] = Task { [settings] in
            await respond(
                to: history,
                conversationId: conversationId,
                messageId: assistant.id,
                settings: settings,
                options: options,
                titleAfterwards: isFirstExchange
            )
        }
    }

    /// Cancels the named conversation's generation, or the active one.
    func stop(conversationId: String? = nil) {
        guard let id = conversationId ?? activeConversationId else { return }
        tasks[id]?.cancel()
    }

    private func respond(
        to history: [Message],
        conversationId: String,
        messageId: String,
        settings: AppSettings,
        options: ToolOptions,
        titleAfterwards: Bool
    ) async {
        do {
            let service = try makeService(settings)
            let tools = ToolRegistry.activeTools(settings: settings, options: options)
            for try await event in service.stream(history, tools: tools, thinkingEnabled: options.thinking) {
                switch event {
                case .text(let token):
                    append(token, to: messageId, in: conversationId)
                case .toolStarted(let record):
                    update(messageId, in: conversationId) { message in
                        message.recordToolStarted(record)
                    }
                case .toolFinished(let id, let result, let isError):
                    update(messageId, in: conversationId) { message in
                        message.recordToolFinished(id: id, result: result, isError: isError)
                    }
                }
            }
            try Task.checkCancellation()
            update(messageId, in: conversationId) { $0.finishStreaming() }
            if titleAfterwards { await retitle(conversationId, using: service) }
        } catch {
            let cancelled = error is CancellationError || (error as? URLError)?.code == .cancelled
            update(messageId, in: conversationId) { message in
                message.finishStreaming()
                if cancelled { message.isCancelled = true }
                else { message.errorMessage = Self.describe(error) }
            }
        }

        generatingConversationIds.remove(conversationId)
        tasks[conversationId] = nil
        persist()
    }

    private func retitle(_ conversationId: String, using service: any ChatService) async {
        guard let index = conversations.firstIndex(where: { $0.id == conversationId }) else { return }
        let request = conversations[index].messages + [Message(
            role: .user,
            content: "Give a short title (2 to 5 words) for this chat. "
                + "Reply with the title only — no quotes, prefixes, or punctuation."
        )]

        do {
            let raw = try await service.generate(request)
            let title = ThoughtParser.parse(raw).answer
                .components(separatedBy: .newlines)
                .map { $0.replacingOccurrences(of: "\"", with: "").trimmingCharacters(in: .whitespacesAndNewlines) }
                .first { line in
                    let lower = line.lowercased()
                    return !line.isEmpty
                        && !lower.hasPrefix("thinking process")
                        && !lower.contains("no conversation")
                }
            guard let title, !title.isEmpty,
                  let index = conversations.firstIndex(where: { $0.id == conversationId }) else { return }
            conversations[index].title = String(title.prefix(60))
        } catch {
            Logger.app.notice("Title generation failed: \(error.localizedDescription)")
        }
    }

    // MARK: - Message updates

    private func update(_ messageId: String, in conversationId: String, _ body: (inout Message) -> Void) {
        guard let conversation = conversations.firstIndex(where: { $0.id == conversationId }),
              let message = conversations[conversation].messages.firstIndex(where: { $0.id == messageId })
        else { return }
        body(&conversations[conversation].messages[message])
    }

    private func append(_ token: String, to messageId: String, in conversationId: String) {
        update(messageId, in: conversationId) { message in
            message.appendStreamToken(token)
        }
    }

    // MARK: - Persistence

    private func persist() {
        conversations.sort { $0.updatedAt > $1.updatedAt }
        let snapshot = conversations
        Task { await store.save(conversations: snapshot) }
    }

    private func scheduleSettingsSave(changedFrom oldValue: AppSettings) {
        guard settings != oldValue else { return }
        settingsSaveTask?.cancel()
        settingsSaveTask = Task { [settings, store] in
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled else { return }
            await store.save(settings: settings)
        }
    }

    // MARK: - Formatting

    /// Builds the wire history: optional system prompt (custom instructions, date/time, tool discipline)
    /// plus cleaned assistant messages (stripping `<think>` traces and preserving compact recent tool results).
    static func prepareHistory(
        _ messages: [Message],
        settings: AppSettings,
        options: ToolOptions,
        now: Date = Date()
    ) -> [Message] {
        var parts: [String] = []
        let custom = settings.systemPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
        if !custom.isEmpty { parts.append(custom) }
        if options.dateTime {
            parts.append("Current local date and time: \(ToolRegistry.currentDateTimeString(now: now)).")
        }
        let hasTools = options.calculator || options.webSearch
        if hasTools {
            var guidance = "Answer greetings, general knowledge, and simple questions directly without calling tools. Only call a tool when you genuinely need external information or an exact numeric calculation."
            if options.webSearch {
                guidance += " Cite sources when you use web results. If search snippets don't contain the exact detail you need, call fetch_webpage on the most promising result URL."
            }
            parts.append(guidance)
        }

        // Preserve compact tool results only for the most recent 2 assistant turns so small context windows stay healthy.
        let recentAssistantIds = Set(messages.filter { $0.role == .assistant }.suffix(2).map(\.id))
        let cleaned: [Message] = messages.map { message in
            guard message.role == .assistant else { return message }
            var copy = message
            var text = message.answerText
            let calls = message.allToolCalls
            if recentAssistantIds.contains(message.id), !calls.isEmpty {
                let summaries = calls.compactMap { call -> String? in
                    guard let result = call.result, !result.isEmpty, !call.isError else { return nil }
                    let snippet = result.count > 350 ? String(result.prefix(350)) + "…" : result
                    return "[\(call.summary)] \(snippet)"
                }
                if !summaries.isEmpty {
                    let contextBlock = "Previous tool results:\n" + summaries.joined(separator: "\n")
                    text = text.isEmpty ? contextBlock : "\(contextBlock)\n\n\(text)"
                }
            }
            copy.content = text
            return copy
        }

        guard !parts.isEmpty else { return cleaned }
        return [Message(role: .system, content: parts.joined(separator: "\n\n"))] + cleaned
    }

    private static func provisionalTitle(_ text: String) -> String {
        let title = text.isEmpty ? "New Chat" : text
        return title.count > 30 ? String(title.prefix(30)) + "…" : title
    }

    private static func describe(_ error: any Error) -> String {
        guard error is URLError else { return error.localizedDescription }
        return "\(error.localizedDescription)\n\nCheck the Ollama host in Settings, "
            + "and that Local Network access is allowed for this app."
    }
}
