import ActivityKit
import UIKit

/// Owned by the main-queue lease coordinator. A Live Activity reports work;
/// it neither grants execution time nor receives remote pushes.
final class AgentLiveActivity: NSObject {
    typealias State = AgentRunAttributes.ContentState
    private typealias Run = Activity<AgentRunAttributes>
    private var activity: Run?
    private var latest: State?
    private var sent: State?
    private var lastSent = Date.distantPast
    private var pending: DispatchWorkItem?
    private var updateTask: Task<Void, Never>?
    private var attempted = false

    func register() {
        // The runtime and all leases are process-local. Capture only the old
        // handles now so a new turn cannot be ended by delayed startup cleanup.
        for orphan in Run.activities {
            Task { await orphan.end(nil, dismissalPolicy: .immediate) }
        }
        NotificationCenter.default.addObserver(
            self, selector: #selector(activated(_:)), name: UIApplication.didBecomeActiveNotification, object: nil
        )
    }

    @objc private func activated(_ notification: Notification) {
        if let latest { publish(latest, force: true) }
    }

    func publish(_ state: State, force: Bool = false) {
        latest = state
        let now = Date()
        guard let activity else {
            // Never re-request a dismissed island during the same set of turns.
            guard !attempted, UIApplication.shared.applicationState == .active,
                  ActivityAuthorizationInfo().areActivitiesEnabled else { return }
            attempted = true
            do {
                self.activity = try Run.request(
                    attributes: AgentRunAttributes(), content: content(state), pushType: nil
                )
                sent = state
                lastSent = now
            } catch {
                // Denial, quotas or unsupported hardware must not interrupt a turn.
                NSLog("2Agent Live Activity unavailable (%ld)", (error as NSError).code)
            }
            return
        }
        let elapsed = now.timeIntervalSince(lastSent)
        guard force || state != sent || elapsed >= 60 else { return }
        if !force && elapsed < 2 {
            // Collapse token bursts, but still send the last phase change.
            if pending == nil {
                let work = DispatchWorkItem { [weak self] in
                    guard let self else { return }
                    self.pending = nil
                    if let latest = self.latest { self.publish(latest, force: true) }
                }
                pending = work
                DispatchQueue.main.asyncAfter(deadline: .now() + min(2, 2 - elapsed), execute: work)
            }
            return
        }
        pending?.cancel()
        pending = nil
        sent = state
        lastSent = now
        let next = content(state)
        let previous = updateTask
        updateTask = Task {
            await previous?.value
            guard !Task.isCancelled, activity.activityState == .active || activity.activityState == .stale else { return }
            await activity.update(next)
        }
    }

    private func content(_ state: State) -> ActivityContent<State> {
        // No callbacks after a force quit or suspension. Hide the timer and
        // running claim until real work (or foreground reconciliation) resumes.
        ActivityContent(state: state, staleDate: Date().addingTimeInterval(180))
    }

    func end() {
        pending?.cancel()
        pending = nil
        latest = nil
        sent = nil
        attempted = false
        updateTask?.cancel()
        updateTask = nil
        guard let activity else { return }
        self.activity = nil
        Task { await activity.end(nil, dismissalPolicy: .immediate) }
    }
}
