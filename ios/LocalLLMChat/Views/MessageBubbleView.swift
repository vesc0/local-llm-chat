import SwiftUI

struct MessageBubbleView: View, Equatable {
    let message: Message

    @State private var isCopied = false
    @State private var previewAttachment: Attachment?

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.message == rhs.message
    }

    private var isUser: Bool { message.role == .user }

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            if isUser {
                Spacer(minLength: 40)
            } else {
                Image(systemName: "sparkles")
                    .font(.system(size: 14, weight: .bold))
                    .frame(width: 28, height: 28)
                    .background(.primary.opacity(0.1), in: .circle)
                    .accessibilityHidden(true)
            }

            VStack(alignment: isUser ? .trailing : .leading, spacing: 4) {
                bubble
                    .background(isUser ? Theme.userBubble : .clear)
                    .clipShape(.rect(cornerRadius: isUser ? 18 : 0))
                footer
            }

            if !isUser { Spacer(minLength: 0) }
        }
        .sheet(item: $previewAttachment) { attachment in
            DocumentPreviewSheet(attachment: attachment)
        }
    }

    @ViewBuilder
    private var bubble: some View {
        let hasSegments = !(message.segments ?? []).isEmpty
        let hasTools = !(message.toolCalls ?? []).isEmpty
        if message.isStreaming && message.content.isEmpty && !hasTools && !hasSegments {
            TypingIndicator()
                .padding(.vertical, 10)
                .accessibilityLabel("Generating response")
        } else {
            VStack(alignment: .leading, spacing: 8) {
                if let attachments = message.attachments, !attachments.isEmpty {
                    AttachmentStrip(
                        attachments: attachments,
                        onUserBubble: isUser,
                        onTapDocument: { previewAttachment = $0 }
                    )
                }

                if isUser {
                    let userText = message.displayUserContent
                    if !userText.isEmpty {
                        MarkdownText(text: userText)
                            .foregroundStyle(.white)
                            .tint(.white)
                    }
                } else if let segments = message.segments, !segments.isEmpty {
                    ForEach(segments) { segment in
                        switch segment.kind {
                        case .thought:
                            let trimmed = segment.text.trimmingCharacters(in: .whitespacesAndNewlines)
                            if !trimmed.isEmpty || (message.isStreaming && segment.duration == nil) {
                                ThoughtPill(
                                    thought: trimmed,
                                    duration: segment.duration,
                                    isThinking: message.isStreaming && segment.duration == nil
                                )
                            }
                        case .toolCall:
                            if let record = segment.toolCall {
                                ToolCallPill(record: record)
                            }
                        case .text:
                            let trimmed = segment.text.trimmingCharacters(in: .whitespacesAndNewlines)
                            if !trimmed.isEmpty {
                                MarkdownText(text: trimmed)
                                    .foregroundStyle(.primary)
                                    .tint(Theme.accent)
                            }
                        }
                    }
                } else {
                    // Legacy fallback for conversations saved before chronological segments.
                    let parsed = ThoughtParser.parse(message.content)
                    if let toolCalls = message.toolCalls, !toolCalls.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            ForEach(toolCalls) { call in
                                ToolCallPill(record: call)
                            }
                        }
                    }
                    if let thought = parsed.thought {
                        ThoughtPill(
                            thought: thought,
                            duration: message.thoughtTime,
                            isThinking: message.isStreaming && parsed.answer.isEmpty
                        )
                    }
                    if !parsed.answer.isEmpty {
                        MarkdownText(text: parsed.answer)
                            .foregroundStyle(.primary)
                            .tint(Theme.accent)
                    }
                }

                if message.isCancelled {
                    Text("(cancelled)").font(.subheadline).foregroundStyle(.red)
                }
                if let error = message.errorMessage {
                    Text(error).font(.subheadline).foregroundStyle(.red)
                }
            }
            .padding(isUser ? 14 : 0)
            .padding(.vertical, isUser ? 0 : 4)
        }
    }

    @ViewBuilder
    private var footer: some View {
        let hasContent = !message.content.isEmpty || !(message.segments ?? []).isEmpty || !(message.toolCalls ?? []).isEmpty
        if !message.isStreaming || hasContent {
            HStack(spacing: 12) {
                Text(message.timestamp, style: .time)
                    .font(.caption2)
                    .foregroundStyle(.secondary)

                if !isUser {
                    Button(action: copy) {
                        Group {
                            if isCopied {
                                Label("Copied", systemImage: "checkmark").labelStyle(.titleAndIcon)
                            } else {
                                Label("Copy", systemImage: "doc.on.doc").labelStyle(.iconOnly)
                            }
                        }
                        .font(.caption)
                        .foregroundStyle(isCopied ? .green : .secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Copy message")
                }
            }
            .padding(.horizontal, isUser ? 4 : 0)
            .padding(.top, 2)
        }
    }

    private func copy() {
        UIPasteboard.general.string = message.answerText
        withAnimation { isCopied = true }
        Task {
            try? await Task.sleep(for: .seconds(2))
            withAnimation { isCopied = false }
        }
    }
}

private struct ThoughtPill: View {
    let thought: String
    let duration: TimeInterval?
    let isThinking: Bool

    @State private var isExpanded = false

    var body: some View {
        DisclosureGroup(isExpanded: $isExpanded) {
            if !thought.isEmpty {
                MarkdownText(text: thought)
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 4)
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "brain")
                if isThinking {
                    ThinkingLabel()
                } else if let seconds = duration {
                    Text("Thought for \(seconds, format: .number.precision(.fractionLength(1)))s")
                } else {
                    Text("Thought Process")
                }
            }
            .font(.subheadline.weight(.medium))
            .foregroundStyle(.secondary)
        }
        .padding(.vertical, 4)
        .padding(.horizontal, 10)
        .background(.secondary.opacity(0.1), in: .rect(cornerRadius: 8))
    }
}

// MARK: - Thought parsing

enum ThoughtParser {
    struct Result {
        let thought: String?
        let answer: String
    }

    private static let regex = try? NSRegularExpression(
        pattern: #"(?i)<(?:think|thought|\|begin_of_thought\|)>([\s\S]*?)(?:</(?:think|thought)>|<\|end_of_thought\|>|$)"#
    )

    private static let openRegex = try? NSRegularExpression(
        pattern: #"(?i)<(?:think|thought|\|begin_of_thought\|)>"#
    )

    private static let closingRegex = try? NSRegularExpression(
        pattern: #"(?i)</(?:think|thought)>|<\|end_of_thought\|>"#
    )

    private static let artifactRegex = try? NSRegularExpression(
        pattern: #"(?i)<channel\|>|<\|channel>(?:thought\s*)?"#
    )

    static func stripArtifacts(_ text: String) -> String {
        guard let artifactRegex, !text.isEmpty else { return text }
        let full = text as NSString
        return artifactRegex.stringByReplacingMatches(
            in: text,
            range: NSRange(location: 0, length: full.length),
            withTemplate: ""
        )
    }

    static func firstOpenTagRange(in text: String) -> Range<String.Index>? {
        guard let openRegex, !text.isEmpty else { return nil }
        let full = text as NSString
        guard let match = openRegex.firstMatch(in: text, range: NSRange(location: 0, length: full.length)) else {
            return nil
        }
        return Range(match.range, in: text)
    }

    static func firstCloseTagRange(in text: String) -> Range<String.Index>? {
        guard let closingRegex, !text.isEmpty else { return nil }
        let full = text as NSString
        guard let match = closingRegex.firstMatch(in: text, range: NSRange(location: 0, length: full.length)) else {
            return nil
        }
        return Range(match.range, in: text)
    }

    /// Splits a reply into its reasoning trace and its answer.
    /// Also handles chat templates (like Qwen 3/3.5 on MLX) that inject `<think>` in the
    /// prompt so the model's output begins mid-thought and emits only the closing `</think>`.
    static func parse(_ content: String) -> Result {
        guard let regex else { return Result(thought: nil, answer: stripArtifacts(content)) }

        let full = content as NSString
        let matches = regex.matches(in: content, range: NSRange(location: 0, length: full.length))
        if !matches.isEmpty {
            let thoughts = matches
                .map { stripArtifacts(full.substring(with: $0.range(at: 1))).trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }

            var answer = content
            for match in matches.reversed() {
                answer = (answer as NSString).replacingCharacters(in: match.range, with: "")
            }

            return Result(
                thought: thoughts.isEmpty ? nil : thoughts.joined(separator: "\n\n"),
                answer: stripArtifacts(answer).trimmingCharacters(in: .whitespacesAndNewlines)
            )
        }

        if let closingRegex {
            let closingMatches = closingRegex.matches(in: content, range: NSRange(location: 0, length: full.length))
            if let lastClose = closingMatches.last {
                let rawThought = full.substring(to: lastClose.range.location)
                let cleanedThought = stripArtifacts(closingRegex.stringByReplacingMatches(
                    in: rawThought,
                    range: NSRange(location: 0, length: (rawThought as NSString).length),
                    withTemplate: "\n\n"
                )).trimmingCharacters(in: .whitespacesAndNewlines)
                let answer = stripArtifacts(full.substring(from: lastClose.range.location + lastClose.range.length))
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                return Result(thought: cleanedThought.isEmpty ? nil : cleanedThought, answer: answer)
            }
        }

        return Result(thought: nil, answer: stripArtifacts(content))
    }
}

// MARK: - Attachments

private struct AttachmentStrip: View {
    let attachments: [Attachment]
    let onUserBubble: Bool
    let onTapDocument: (Attachment) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(attachments) { attachment in
                    switch attachment.type {
                    case .image:
                        if let filename = attachment.filename {
                            AttachmentImage(filename: filename, size: 150)
                        }
                    case .pdf, .text:
                        DocumentChip(attachment: attachment, onUserBubble: onUserBubble) {
                            onTapDocument(attachment)
                        }
                    }
                }
            }
        }
    }
}

struct DocumentChip: View {
    let attachment: Attachment
    var onUserBubble: Bool = false
    let onTap: () -> Void

    private var iconName: String {
        attachment.type == .pdf ? "doc.text.fill" : "doc.plaintext.fill"
    }

    private var iconColor: Color {
        if onUserBubble { return .white }
        return attachment.type == .pdf ? .red : .secondary
    }

    private var subtitle: String {
        let kind = attachment.type == .pdf ? "PDF" : "Text"
        guard let chars = attachment.extractedText?.count, chars > 0 else { return kind }
        if chars >= 1000 {
            return "\(kind) · \(String(format: "%.1f", Double(chars) / 1000.0))k chars"
        }
        return "\(kind) · \(chars) chars"
    }

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 8) {
                Image(systemName: iconName)
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(iconColor)
                VStack(alignment: .leading, spacing: 1) {
                    Text(attachment.label)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(onUserBubble ? .white : .primary)
                        .lineLimit(1)
                    Text(subtitle)
                        .font(.caption2)
                        .foregroundStyle(onUserBubble ? .white.opacity(0.8) : .secondary)
                        .lineLimit(1)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .frame(maxWidth: 220, alignment: .leading)
            .background(
                onUserBubble ? Color.white.opacity(0.18) : Theme.surface,
                in: .rect(cornerRadius: 10)
            )
        }
        .buttonStyle(.plain)
        .accessibilityLabel("View attached file \(attachment.label)")
    }
}

struct DocumentPreviewSheet: View {
    let attachment: Attachment
    @Environment(\.dismiss) private var dismiss
    @State private var isCopied = false

    var body: some View {
        NavigationStack {
            ScrollView {
                Text(attachment.extractedText ?? "No text content available.")
                    .font(.body)
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding()
            }
            .navigationTitle(attachment.label)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if let text = attachment.extractedText, !text.isEmpty {
                        Button {
                            UIPasteboard.general.string = text
                            isCopied = true
                            Task {
                                try? await Task.sleep(for: .seconds(2))
                                isCopied = false
                            }
                        } label: {
                            Label(isCopied ? "Copied" : "Copy", systemImage: isCopied ? "checkmark" : "doc.on.doc")
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

struct AttachmentImage: View {
    let filename: String
    let size: CGFloat

    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().aspectRatio(contentMode: .fill)
            } else {
                Theme.surface
            }
        }
        .frame(width: size, height: size)
        .clipShape(.rect(cornerRadius: 8))
        .task {
            let url = AttachmentStore.shared.url(for: filename)
            image = await Task.detached(priority: .userInitiated) {
                UIImage(contentsOfFile: url.path)
            }.value
        }
        .accessibilityLabel("Attached image")
    }
}

struct DocumentThumbnail: View {
    let icon: String
    let color: Color

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 8).fill(Theme.surface)
            Image(systemName: icon).font(.system(size: 24)).foregroundStyle(color)
        }
        .frame(width: 60, height: 60)
    }
}

// MARK: - Activity indicators

private struct TypingIndicator: View {
    @State private var isAnimating = false

    var body: some View {
        HStack(spacing: 4) {
            ForEach(0..<3, id: \.self) { index in
                Circle()
                    .frame(width: 6, height: 6)
                    .scaleEffect(isAnimating ? 1 : 0.5)
                    .opacity(isAnimating ? 1 : 0.3)
                    .animation(
                        .easeInOut(duration: 0.6).repeatForever().delay(Double(index) * 0.2),
                        value: isAnimating
                    )
            }
        }
        .onAppear { isAnimating = true }
    }
}

private struct ThinkingLabel: View {
    @State private var isGlowing = false

    var body: some View {
        HStack(spacing: 4) {
            Text("Thinking")
            HStack(spacing: 2) {
                ForEach(0..<3, id: \.self) { index in
                    Circle()
                        .fill(.secondary)
                        .frame(width: 3, height: 3)
                        .opacity(isGlowing ? 1 : 0.3)
                        .animation(
                            .easeInOut(duration: 0.6).repeatForever().delay(Double(index) * 0.2),
                            value: isGlowing
                        )
                }
            }
            .offset(y: 4)
        }
        .opacity(isGlowing ? 1 : 0.7)
        .animation(.easeInOut(duration: 1.2).repeatForever(autoreverses: true), value: isGlowing)
        .onAppear { isGlowing = true }
    }
}

private struct ToolCallPill: View {
    let record: ToolCallRecord
    @State private var isExpanded = false

    private var iconName: String {
        switch record.name {
        case "web_search": "magnifyingglass"
        case "fetch_webpage": "globe"
        case "get_current_datetime": "clock"
        case "calculate": "function"
        default: "wrench"
        }
    }

    var body: some View {
        DisclosureGroup(isExpanded: $isExpanded) {
            VStack(alignment: .leading, spacing: 6) {
                if !record.arguments.isEmpty {
                    Text(record.arguments)
                        .font(.caption.monospaced())
                        .foregroundStyle(.secondary)
                }
                if let result = record.result, !result.isEmpty {
                    Text(result.count > 600 ? String(result.prefix(600)) + "…" : result)
                        .font(.caption)
                        .foregroundStyle(record.isError ? .red : .secondary)
                        .textSelection(.enabled)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 4)
        } label: {
            HStack(spacing: 6) {
                if record.isRunning {
                    ProgressView().controlSize(.mini)
                } else {
                    Image(systemName: iconName)
                        .foregroundStyle(record.isError ? .red : Theme.accent)
                }
                Text(record.summary)
                    .lineLimit(1)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
        .padding(.horizontal, 10)
        .background(.secondary.opacity(0.1), in: .rect(cornerRadius: 8))
    }
}
