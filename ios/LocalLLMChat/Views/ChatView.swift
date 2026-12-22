import SwiftUI

struct ChatView: View {
    @EnvironmentObject private var viewModel: ChatViewModel
    @State private var inputText = ""

    private var canStartNewChat: Bool {
        !(viewModel.activeConversation?.messages.isEmpty ?? true)
    }

    var body: some View {
        Group {
            if let conversation = viewModel.activeConversation {
                ChatTranscriptView(conversation: conversation, inputText: $inputText)
                    .id(conversation.id)
            }
        }
        .navigationTitle(viewModel.activeConversation?.title ?? "Chat")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    viewModel.createConversation()
                } label: {
                    Image(systemName: "plus.bubble")
                }
                .disabled(!canStartNewChat)
                .accessibilityLabel("New Chat")
            }
        }
    }
}

private struct ChatTranscriptView: View {
    let conversation: Conversation
    @Binding var inputText: String

    @State private var scrollPosition = ScrollPosition(edge: .bottom)
    @State private var isAtBottom = true
    @State private var shouldAutoScroll = true
    @State private var isUserDragging = false

    private static let dayFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateStyle = .medium
        formatter.timeStyle = .none
        formatter.doesRelativeDateFormatting = true
        return formatter
    }()

    private var showScrollToBottomButton: Bool {
        !isAtBottom && !shouldAutoScroll && !conversation.messages.isEmpty
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                ForEach(Self.items(from: conversation.messages)) { item in
                    switch item {
                    case .day(let day):
                        Text(Self.dayFormatter.string(from: day))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(.vertical, 8)
                    case .message(let message):
                        MessageBubbleView(message: message)
                            .equatable()
                            .padding(.bottom, message.id == conversation.messages.last?.id ? 8 : 16)
                    }
                }
            }
            .padding(.horizontal)
            .padding(.top, 12)
            .frame(maxWidth: .infinity, alignment: .top)
            .scrollTargetLayout()
        }
        .scrollPosition($scrollPosition)
        .scrollDismissesKeyboard(.interactively)
        .onScrollGeometryChange(for: ScrollMetrics.self) { geo in
            let distanceFromBottom = geo.contentSize.height - geo.visibleRect.maxY
            return ScrollMetrics(
                isAtBottom: distanceFromBottom <= 40,
                contentHeight: Int(geo.contentSize.height.rounded()),
                visibleHeight: Int(geo.visibleRect.height.rounded())
            )
        } action: { oldMetrics, newMetrics in
            isAtBottom = newMetrics.isAtBottom
            let didContentChange = newMetrics.contentHeight != oldMetrics.contentHeight
            let didViewportShrink = newMetrics.visibleHeight < oldMetrics.visibleHeight

            if newMetrics.isAtBottom && !isUserDragging {
                shouldAutoScroll = true
            }
            if shouldAutoScroll && !isUserDragging && (didContentChange || didViewportShrink) {
                scrollPosition.scrollTo(edge: .bottom)
            }
        }
        .onScrollPhaseChange { _, newPhase in
            switch newPhase {
            case .interacting:
                isUserDragging = true
                shouldAutoScroll = false
            case .decelerating:
                isUserDragging = false
            case .idle:
                isUserDragging = false
                if isAtBottom {
                    shouldAutoScroll = true
                }
            default:
                break
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            ChatInputView(inputText: $inputText)
                .overlay(alignment: .top) {
                    if showScrollToBottomButton {
                        Button {
                            shouldAutoScroll = true
                            withAnimation(.easeOut(duration: 0.22)) {
                                scrollPosition.scrollTo(edge: .bottom)
                            }
                        } label: {
                            Image(systemName: "arrow.down")
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(.primary)
                                .frame(width: 34, height: 34)
                                .background(.ultraThinMaterial, in: .circle)
                                .overlay(Circle().stroke(.primary.opacity(0.1), lineWidth: 0.5))
                                .shadow(color: .black.opacity(0.15), radius: 4, y: 2)
                        }
                        .accessibilityLabel("Scroll to latest message")
                        .offset(y: -42)
                        .transition(.opacity.combined(with: .scale(scale: 0.85)))
                    }
                }
                .animation(.easeInOut(duration: 0.18), value: showScrollToBottomButton)
        }
        .onAppear {
            guard !conversation.messages.isEmpty else { return }
            scrollPosition.scrollTo(edge: .bottom)
        }
        .onChange(of: conversation.messages.count) {
            shouldAutoScroll = true
            withAnimation(.easeOut(duration: 0.2)) {
                scrollPosition.scrollTo(edge: .bottom)
            }
        }
    }

    private struct ScrollMetrics: Equatable {
        let isAtBottom: Bool
        let contentHeight: Int
        let visibleHeight: Int
    }

    private enum TranscriptItem: Identifiable {
        case day(Date)
        case message(Message)

        var id: String {
            switch self {
            case .day(let date): "day-\(Int(date.timeIntervalSince1970))"
            case .message(let message): message.id
            }
        }
    }

    /// Flattens day headers and messages in a single pass with stable IDs.
    private static func items(from messages: [Message]) -> [TranscriptItem] {
        var result: [TranscriptItem] = []
        var lastDay: Date?
        for message in messages {
            let day = Calendar.current.startOfDay(for: message.timestamp)
            if day != lastDay {
                result.append(.day(day))
                lastDay = day
            }
            result.append(.message(message))
        }
        return result
    }
}
