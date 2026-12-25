import SwiftUI

struct MLXModelSelectionView: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var viewModel: ChatViewModel
    @ObservedObject private var modelManager = LocalModelManager.shared

    @State private var repoId = ""

    private var canDownload: Bool {
        !repoId.trimmingCharacters(in: .whitespaces).isEmpty
    }

    var body: some View {
        Form {
            Section {
                TextField("Hugging Face repo id", text: $repoId)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()

                if modelManager.isDownloading {
                    HStack(spacing: 12) {
                        ProgressView(value: modelManager.downloadProgress).tint(Theme.accent)
                        Button("Cancel download", systemImage: "xmark.circle.fill") {
                            modelManager.cancelDownload()
                        }
                        .labelStyle(.iconOnly)
                        .foregroundStyle(.red)
                        .font(.title3)
                    }
                } else {
                    Button {
                        Task {
                            await modelManager.download(repoId: repoId)
                            repoId = ""
                        }
                    } label: {
                        Label("Download", systemImage: "arrow.down.circle.fill")
                            .foregroundStyle(canDownload ? AnyShapeStyle(Theme.accent) : AnyShapeStyle(.secondary))
                    }
                    .disabled(!canDownload)
                }

                if !modelManager.downloadStatus.isEmpty {
                    Text(modelManager.downloadStatus)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } header: {
                Text("Download")
            } 

            Section {
                if modelManager.downloadedModels.isEmpty {
                    Text("No models downloaded yet.").foregroundStyle(.secondary)
                } else {
                    Text("Tap a model to select it. Swipe left to delete.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .listRowSeparator(.hidden)
                        .listRowInsets(EdgeInsets(top: 10, leading: 20, bottom: 0, trailing: 20))

                    ForEach(modelManager.downloadedModels) { model in
                        Button { select(model) } label: { row(model) }
                    }
                    .onDelete(perform: delete)
                }
            } header: {
                Text("Downloaded")
            }
        }
        .navigationTitle("Models")
        .task {
            modelManager.clearStatus()
            await modelManager.scanModels()
        }
    }

    private func select(_ model: MLXModel) {
        viewModel.settings.localModelName = model.repoId
        viewModel.settings.engine = .mlx
        dismiss()
    }

    private func delete(_ offsets: IndexSet) {
        let models = offsets.map { modelManager.downloadedModels[$0] }
        Task {
            for model in models {
                await modelManager.delete(model)
                if viewModel.settings.localModelName == model.repoId {
                    viewModel.settings.localModelName = ""
                }
            }
        }
    }

    private func row(_ model: MLXModel) -> some View {
        let isSelected = viewModel.settings.localModelName == model.repoId
            && viewModel.settings.engine == .mlx

        return HStack(alignment: .top, spacing: 10) {
            VStack(alignment: .leading, spacing: 4) {
                Text(model.name)
                    .font(.headline)
                    .fontWeight(isSelected ? .bold : .regular)
                    .foregroundStyle(isSelected ? Theme.accent : .primary)
                Text(model.namespace).font(.caption).foregroundStyle(.secondary)

                BadgeFlowLayout(spacing: 5, lineSpacing: 5) {
                    ForEach(model.capabilities, id: \.self) { capability in
                        Badge(capability, color: Self.badgeColor(for: capability))
                    }
                    if let context = model.contextLength, context >= 1024 {
                        Badge("\(context / 1024)k context", color: .green)
                    }
                    if let parameters = model.parameterCount, !parameters.isEmpty {
                        Badge("\(parameters) params", color: .orange)
                    }
                    if let quant = model.quantization, !quant.isEmpty {
                        Badge("\(quant) quant", color: .secondary)
                    }
                    Badge("\(model.sizeString) on disk", color: .teal)
                }
                .padding(.top, 2)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if isSelected {
                Image(systemName: "checkmark.circle.fill")
                    .foregroundStyle(Theme.accent)
                    .padding(.top, 2)
            }
        }
        .padding(.vertical, 4)
    }

    private static func badgeColor(for capability: String) -> Color {
        switch capability {
        case "Tools": .blue
        case "Thinking": .indigo
        case "Vision": .purple
        default: .secondary
        }
    }
}

/// A true wrapping flow layout so badges flow onto multiple lines without ever clipping.
struct BadgeFlowLayout: Layout {
    var spacing: CGFloat = 5
    var lineSpacing: CGFloat = 5

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var x: CGFloat = 0
        var y: CGFloat = 0
        var lineHeight: CGFloat = 0
        var totalWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > maxWidth {
                x = 0
                y += lineHeight + lineSpacing
                lineHeight = 0
            }
            lineHeight = max(lineHeight, size.height)
            x += size.width + spacing
            totalWidth = max(totalWidth, x - spacing)
        }
        return CGSize(width: min(totalWidth, maxWidth), height: y + lineHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var lineHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX {
                x = bounds.minX
                y += lineHeight + lineSpacing
                lineHeight = 0
            }
            subview.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            lineHeight = max(lineHeight, size.height)
            x += size.width + spacing
        }
    }
}

struct Badge: View {
    let text: String
    let color: Color

    init(_ text: String, color: Color) {
        self.text = text
        self.color = color
    }

    var body: some View {
        Text(text)
            .font(.caption2.weight(.medium))
            .lineLimit(1)
            .fixedSize()
            .padding(.horizontal, 6)
            .padding(.vertical, 2.5)
            .background(color.opacity(0.15), in: .rect(cornerRadius: 4))
            .foregroundStyle(color)
    }
}
