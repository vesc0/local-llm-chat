import SwiftUI

struct AttachmentManagerView: View {
    @State private var images: [URL] = []
    @State private var preview: PreviewedImage?

    var body: some View {
        List {
            if images.isEmpty {
                ContentUnavailableView("No Images", systemImage: "photo.on.rectangle")
            } else {
                ForEach(images, id: \.self) { url in
                    Button { preview = PreviewedImage(url: url) } label: { row(url) }
                        .foregroundStyle(.primary)
                }
                .onDelete(perform: delete)
            }
        }
        .navigationTitle("Uploaded Images")
        .task { await load() }
        .sheet(item: $preview) { item in
            NavigationStack {
                ImagePreview(url: item.url) {
                    Task {
                        await AttachmentStore.shared.delete(filenames: [item.url.lastPathComponent])
                        preview = nil
                        await load()
                    }
                }
            }
        }
    }

    private func row(_ url: URL) -> some View {
        HStack {
            AttachmentImage(filename: url.lastPathComponent, size: 60)
            VStack(alignment: .leading) {
                Text(url.lastPathComponent).font(.subheadline).lineLimit(1)
                if let attributes = try? FileManager.default.attributesOfItem(atPath: url.path),
                   let size = attributes[.size] as? Int64,
                   let date = attributes[.creationDate] as? Date {
                    Text("\(ByteCountFormatter.file.string(fromByteCount: size)) • \(date, style: .date)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func delete(_ offsets: IndexSet) {
        let filenames = offsets.map { images[$0].lastPathComponent }
        images.remove(atOffsets: offsets)
        Task { await AttachmentStore.shared.delete(filenames: filenames) }
    }

    private func load() async {
        images = await AttachmentStore.shared.listImages()
    }
}

private struct ImagePreview: View {
    let url: URL
    let onDelete: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFit().padding()
            } else {
                ProgressView()
            }
        }
        .navigationTitle("Image")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("Done") { dismiss() }
            }
            ToolbarItem(placement: .destructiveAction) {
                Button("Delete", systemImage: "trash", role: .destructive, action: onDelete)
                    .labelStyle(.iconOnly)
                    .tint(.red)
            }
        }
        .task {
            image = await Task.detached(priority: .userInitiated) {
                UIImage(contentsOfFile: url.path)
            }.value
        }
    }
}

private struct PreviewedImage: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

struct UploadedFilesView: View {
    @EnvironmentObject private var viewModel: ChatViewModel
    @State private var previewAttachment: Attachment?

    private struct FileEntry: Identifiable {
        let conversationId: String
        let conversationTitle: String
        let messageId: String
        let timestamp: Date
        let attachment: Attachment

        var id: String { "\(conversationId)-\(messageId)-\(attachment.id)" }
    }

    private var entries: [FileEntry] {
        viewModel.conversations.flatMap { conversation in
            conversation.messages.flatMap { message in
                (message.attachments ?? [])
                    .filter { $0.type != .image }
                    .map { attachment in
                        FileEntry(
                            conversationId: conversation.id,
                            conversationTitle: conversation.title,
                            messageId: message.id,
                            timestamp: message.timestamp,
                            attachment: attachment
                        )
                    }
            }
        }
        .sorted { $0.timestamp > $1.timestamp }
    }

    var body: some View {
        List {
            if entries.isEmpty {
                ContentUnavailableView("No Uploaded Files", systemImage: "doc.text")
            } else {
                ForEach(entries) { entry in
                    Button { previewAttachment = entry.attachment } label: { row(entry) }
                        .foregroundStyle(.primary)
                }
                .onDelete(perform: delete)
            }
        }
        .navigationTitle("Uploaded Files")
        .sheet(item: $previewAttachment) { attachment in
            DocumentPreviewSheet(attachment: attachment)
        }
    }

    private func row(_ entry: FileEntry) -> some View {
        let isPdf = entry.attachment.type == .pdf
        let chars = entry.attachment.extractedText?.count ?? 0
        let sizeText = chars >= 1000
            ? String(format: "%.1fk chars", Double(chars) / 1000.0)
            : "\(chars) chars"

        return HStack(spacing: 12) {
            ZStack {
                RoundedRectangle(cornerRadius: 8)
                    .fill(Theme.surface)
                    .frame(width: 44, height: 44)
                Image(systemName: isPdf ? "doc.text.fill" : "doc.plaintext.fill")
                    .font(.system(size: 20))
                    .foregroundStyle(isPdf ? .red : .secondary)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(entry.attachment.label)
                    .font(.subheadline.weight(.medium))
                    .lineLimit(1)
                Text("\(isPdf ? "PDF" : "Text") · \(sizeText) • \(entry.timestamp, style: .date)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Text(entry.conversationTitle)
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
            }
        }
        .padding(.vertical, 2)
    }

    private func delete(_ offsets: IndexSet) {
        let current = entries
        for idx in offsets {
            let entry = current[idx]
            viewModel.deleteDocumentAttachment(
                conversationId: entry.conversationId,
                messageId: entry.messageId,
                attachmentId: entry.attachment.id
            )
        }
    }
}
