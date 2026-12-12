import ActivityKit
import Foundation

// This is the entire lock-screen payload. Never include session IDs, user
// messages, tool names, paths, or free-form status text from the bridge.
struct AgentRunAttributes: ActivityAttributes {
    enum Phase: String, Codable, Hashable {
        case starting, reasoning, writing, tool, working, queued

        init(detail: String) {
            switch detail {
            case "Reasoning": self = .reasoning
            case "Writing response": self = .writing
            case _ where detail.hasPrefix("Running "): self = .tool
            default: self = .working
            }
        }

        var title: String {
            switch self {
            case .starting: return AgentRunAttributes.localized("Starting", "正在启动")
            case .reasoning: return AgentRunAttributes.localized("Thinking", "正在思考")
            case .writing: return AgentRunAttributes.localized("Writing response", "正在回复")
            case .tool: return AgentRunAttributes.localized("Using tools", "正在调用工具")
            case .working: return AgentRunAttributes.localized("Running", "正在运行")
            case .queued: return AgentRunAttributes.localized("Waiting for iOS", "等待系统调度")
            }
        }
    }

    struct ContentState: Codable, Hashable {
        let startedAt: Date
        let count: Int
        let phase: Phase

        init?(runs: [(startedAt: Date, phase: Phase)], queued: Bool) {
            guard let first = runs.min(by: { $0.startedAt < $1.startedAt }) else { return nil }
            startedAt = first.startedAt
            count = runs.count
            let samePhase = runs.allSatisfy { $0.phase == first.phase }
            phase = queued ? .queued : (samePhase ? first.phase : .working)
        }

        var summary: String {
            count == 1 ? phase.title : AgentRunAttributes.localized("\(count) tasks", "\(count) 个任务") + " · " + phase.title
        }
    }

    static func localized(_ english: String, _ chinese: String) -> String {
        Locale.preferredLanguages.first?.hasPrefix("zh") == true ? chinese : english
    }
}
