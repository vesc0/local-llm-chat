import SwiftUI
import UIKit

struct AgentSettingsView: View {
    @EnvironmentObject private var viewModel: ChatViewModel

    var body: some View {
        Form {
            Section {
                ZStack(alignment: .topLeading) {
                    if viewModel.settings.systemPrompt.isEmpty {
                        Text("Optional instructions sent with every chat…")
                            .foregroundStyle(.secondary.opacity(0.6))
                            .padding(.top, 6)
                            .allowsHitTesting(false)
                    }
                    FixedTextEditor(text: $viewModel.settings.systemPrompt)
                        .frame(height: 140)
                }
            } header: {
                Text("Custom Instructions")
            } footer: {
                Text("Guides how the assistant responds (tone, language, formatting).")
            }

            Section {
                Picker("Provider", selection: $viewModel.settings.webSearchProvider) {
                    ForEach(WebSearchProvider.allCases, id: \.self) { provider in
                        Text(provider.label).tag(provider)
                    }
                }

                switch viewModel.settings.webSearchProvider {
                case .duckDuckGo:
                    EmptyView()
                case .searxng:
                    TextField("http://192.168.1.10:8080", text: $viewModel.settings.searxngUrl)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                case .tavily, .brave:
                    SecureField("API Key", text: $viewModel.settings.webSearchApiKey)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
            } header: {
                Text("Web Search")
            } footer: {
                switch viewModel.settings.webSearchProvider {
                case .duckDuckGo:
                    Text("Works out of the box with no API key. Enable Web Search from the Tools menu in chat.")
                case .searxng:
                    Text("Enter the base URL of your self-hosted SearXNG instance with JSON format enabled.")
                case .tavily:
                    Text("Uses Tavily Search API (tavily.com).")
                case .brave:
                    Text("Uses Brave Search API (api.search.brave.com).")
                }
            }
        }
        .navigationTitle("Tools & Instructions")
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Fixed-height scrollable `UITextView` wrapper that avoids SwiftUI `Form` cell-height
/// jitter when pressing Return inside a `TextEditor`.
private struct FixedTextEditor: UIViewRepresentable {
    @Binding var text: String

    func makeCoordinator() -> Coordinator { Coordinator(text: $text) }

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.delegate = context.coordinator
        view.isScrollEnabled = true
        view.backgroundColor = .clear
        view.font = .preferredFont(forTextStyle: .body)
        view.adjustsFontForContentSizeCategory = true
        view.textColor = .label
        view.textContainerInset = UIEdgeInsets(top: 6, left: 0, bottom: 6, right: 0)
        view.textContainer.lineFragmentPadding = 0
        view.text = text
        return view
    }

    func updateUIView(_ uiView: UITextView, context: Context) {
        if uiView.text != text {
            uiView.text = text
        }
    }

    final class Coordinator: NSObject, UITextViewDelegate {
        @Binding var text: String
        init(text: Binding<String>) { _text = text }

        func textViewDidChange(_ textView: UITextView) {
            text = textView.text
        }
    }
}
