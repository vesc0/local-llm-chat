import FoundationModels

struct AppleIntelligenceService: ChatService {
    func stream(_ messages: [Message]) -> AsyncThrowingStream<String, any Error> {
        AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    let history = Transcript(entries: messages.dropLast().map(Transcript.Entry.init))
                    let session = LanguageModelSession(transcript: history)
                    var sent = ""
                    // Snapshots are cumulative; yield only the new suffix.
                    for try await snapshot in session.streamResponse(to: messages.last?.content ?? "") {
                        continuation.yield(String(snapshot.content.dropFirst(sent.count)))
                        sent = snapshot.content
                    }
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }
}

extension SystemLanguageModel.Availability {
    var reason: String? {
        switch self {
        case .available: nil
        case .unavailable(.deviceNotEligible): "This device doesn't support Apple Intelligence."
        case .unavailable(.appleIntelligenceNotEnabled): "Turn on Apple Intelligence in the Settings app."
        case .unavailable(.modelNotReady): "Apple Intelligence is still downloading. Try again later."
        case .unavailable: "Apple Intelligence is unavailable."
        }
    }
}

private extension Transcript.Entry {
    init(_ message: Message) {
        let segments: [Transcript.Segment] = [.text(.init(content: message.content))]
        switch message.role {
        case .system: self = .instructions(.init(segments: segments, toolDefinitions: []))
        case .user: self = .prompt(.init(segments: segments))
        case .assistant: self = .response(.init(assetIDs: [], segments: segments))
        }
    }
}
