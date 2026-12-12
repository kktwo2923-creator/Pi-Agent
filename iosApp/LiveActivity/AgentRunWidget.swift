import ActivityKit
import SwiftUI
import WidgetKit

@main
struct AgentRunWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: AgentRunAttributes.self) { context in
            let status = RunStatus(context: context)
            HStack(spacing: 12) {
                status.symbol.font(.title2)
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(0.09), in: Circle())
                VStack(alignment: .leading, spacing: 3) {
                    Text("2Agent").font(.caption.weight(.semibold)).foregroundStyle(.white.opacity(0.75))
                    Text(status.summary).font(.headline).lineLimit(2).minimumScaleFactor(0.8)
                }
                Spacer(minLength: 0)
                status.timer.font(.title3.weight(.semibold))
            }
            .padding(16)
            .foregroundStyle(.white)
            .activityBackgroundTint(Color(red: 0.07, green: 0.09, blue: 0.13))
            .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            let status = RunStatus(context: context)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    HStack(spacing: 6) {
                        status.symbol
                        Text("2Agent").font(.headline)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    status.timer.font(.headline)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    Text(status.summary)
                        .font(.subheadline)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                HStack(spacing: 3) {
                    status.symbol
                    if context.state.count > 1 && !context.isStale {
                        Text(context.state.count > 99 ? "99+" : "\(context.state.count)").font(.caption2.bold())
                    }
                }
            } compactTrailing: {
                status.timer.font(.caption.weight(.semibold)).frame(width: 49, alignment: .trailing)
            } minimal: {
                status.symbol
            }
            .keylineTint(status.tint)
        }
    }
}

private struct RunStatus {
    let context: ActivityViewContext<AgentRunAttributes>

    var summary: String {
        context.isStale ? AgentRunAttributes.localized("Open to check status", "打开应用查看进度") : context.state.summary
    }

    var tint: Color { context.isStale || context.state.phase == .queued ? .orange : .mint }

    private var icon: String {
        if context.isStale { return "questionmark.circle" }
        switch context.state.phase {
        case .starting, .queued: return "hourglass"
        case .reasoning: return "brain"
        case .writing: return "pencil.line"
        case .tool: return "wrench.and.screwdriver.fill"
        case .working: return "waveform"
        }
    }

    var symbol: some View {
        Image(systemName: icon).foregroundStyle(tint).accessibilityLabel(Text("2Agent · \(summary)"))
    }

    @ViewBuilder var timer: some View {
        if context.isStale {
            Text("—").foregroundStyle(tint)
        } else {
            Text(context.state.startedAt, style: .timer)
                .monospacedDigit()
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .multilineTextAlignment(.trailing)
                .foregroundStyle(tint)
        }
    }
}
