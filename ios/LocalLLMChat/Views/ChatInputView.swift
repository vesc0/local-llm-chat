import SwiftUI
import PhotosUI

struct ChatInputView: View {
    @EnvironmentObject private var viewModel: ChatViewModel
    @Binding var inputText: String

    @State private var photoItem: PhotosPickerItem?
    @State private var showPhotoPicker = false
    @State private var showDocumentPicker = false
    @State private var showToolsPopover = false
    @State private var previewAttachment: Attachment?

    private var canSend: Bool {
        !inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || !viewModel.pendingAttachments.isEmpty
    }

    var body: some View {
        VStack(spacing: 10) {
            if !viewModel.pendingAttachments.isEmpty { pendingRow }

            HStack(alignment: .bottom, spacing: 8) {
                attachMenu
                toolsMenu
                composer
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 8)
        }
        .padding(.top, 10)
        .photosPicker(isPresented: $showPhotoPicker, selection: $photoItem, matching: .images)
        .fileImporter(
            isPresented: $showDocumentPicker,
            allowedContentTypes: [.pdf, .plainText, .commaSeparatedText]
        ) { result in
            guard case .success(let url) = result else { return }
            Task { await viewModel.attachDocument(url: url) }
        }
        .onChange(of: photoItem) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self) {
                    await viewModel.attachImage(data: data)
                }
                photoItem = nil
            }
        }
        .sheet(item: $previewAttachment) { attachment in
            DocumentPreviewSheet(attachment: attachment)
        }
    }

    private var pendingRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 12) {
                ForEach(viewModel.pendingAttachments) { attachment in
                    ZStack(alignment: .topTrailing) {
                        switch attachment.type {
                        case .image:
                            if let filename = attachment.filename {
                                AttachmentImage(filename: filename, size: 60)
                            }
                        case .pdf, .text:
                            DocumentChip(attachment: attachment) {
                                previewAttachment = attachment
                            }
                        }

                        Button {
                            viewModel.removePendingAttachment(id: attachment.id)
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 16))
                                .foregroundStyle(.white, .black.opacity(0.7))
                        }
                        .accessibilityLabel("Remove attachment")
                        .offset(x: 8, y: -8)
                    }
                    .padding(.top, 8)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private var attachMenu: some View {
        Menu {
            Button("Photo Library", systemImage: "photo") { showPhotoPicker = true }
            Button("Choose File", systemImage: "doc") { showDocumentPicker = true }
        } label: {
            Image(systemName: "plus")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 36, height: 36)
                .background(.ultraThinMaterial, in: .circle)
        }
        .accessibilityLabel("Add attachment")
        .padding(.bottom, 2)
    }

    private var toolsMenu: some View {
        Button {
            showToolsPopover.toggle()
        } label: {
            Image(systemName: "slider.horizontal.3")
                .font(.system(size: 16, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 36, height: 36)
                .background(.ultraThinMaterial, in: .circle)
        }
        .accessibilityLabel("Tools and options")
        .padding(.bottom, 2)
        .popover(isPresented: $showToolsPopover, arrowEdge: .bottom) {
            VStack(spacing: 0) {
                toolToggleRow("Web Search", icon: "globe", isOn: $viewModel.toolOptions.webSearch)
                Divider().padding(.leading, 40)
                toolToggleRow("Date & Time", icon: "clock", isOn: $viewModel.toolOptions.dateTime)
                Divider().padding(.leading, 40)
                toolToggleRow("Math", icon: "function", isOn: $viewModel.toolOptions.calculator)
                Divider().padding(.leading, 40)
                toolToggleRow("Thinking", icon: "brain", isOn: $viewModel.toolOptions.thinking)
            }
            .frame(width: 240)
            .padding(.vertical, 4)
            .presentationCompactAdaptation(.popover)
        }
    }

    private func toolToggleRow(_ title: String, icon: String, isOn: Binding<Bool>) -> some View {
        let enabled = isOn.wrappedValue
        return Button {
            withAnimation(.easeInOut(duration: 0.15)) {
                isOn.wrappedValue.toggle()
            }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(enabled ? Theme.accent : .secondary.opacity(0.6))
                    .frame(width: 20)
                Text(title)
                    .font(.subheadline.weight(enabled ? .medium : .regular))
                    .foregroundStyle(enabled ? .primary : .secondary)
                Spacer()
                Capsule()
                    .fill(enabled ? Theme.accent : Color.secondary.opacity(0.28))
                    .frame(width: 36, height: 22)
                    .overlay(alignment: enabled ? .trailing : .leading) {
                        Circle()
                            .fill(.white)
                            .shadow(color: .black.opacity(0.15), radius: 1, y: 1)
                            .frame(width: 18, height: 18)
                            .padding(2)
                    }
            }
            .contentShape(Rectangle())
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
        }
        .buttonStyle(.plain)
    }

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 4) {
            TextField("Type a message…", text: $inputText, axis: .vertical)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .lineLimit(1...5)

            if viewModel.isGenerating {
                circleButton("stop.fill", background: Color(.label), foreground: Color(.systemBackground)) {
                    viewModel.stop()
                }
                .accessibilityLabel("Stop generating")
            } else {
                circleButton("arrow.up", background: canSend ? Theme.accent : Color(.systemGray3), foreground: .white) {
                    let text = inputText
                    inputText = ""
                    viewModel.send(text)
                }
                .accessibilityLabel("Send message")
                .disabled(!canSend)
            }
        }
        .background(.ultraThinMaterial, in: .rect(cornerRadius: 20))
    }

    private func circleButton(
        _ symbol: String,
        background: Color,
        foreground: Color,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(foreground)
                .frame(width: 32, height: 32)
                .background(background, in: .circle)
        }
        .padding([.trailing, .bottom], 4)
    }
}
