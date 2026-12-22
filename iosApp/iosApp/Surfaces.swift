import ActivityKit
import Foundation
import Lollo
import UIKit
import WidgetKit

/// The app's side of its surfaces outside the window (`SurfaceHost` in the Kotlin
/// framework, android/lollo-ios's LolloSurfaces.kt): it writes the widget payload
/// to the App Group container and reloads the widgets and the control, and runs
/// the run's and the rest's Live Activities. The Kotlin side calls it on the main
/// thread whenever what they show changes.
final class Surfaces: NSObject, SurfaceHost {
    static let shared = Surfaces()

    /// Hand the surfaces to the Kotlin app. Once, at launch, before the UI.
    func install() {
        if #available(iOS 16.2, *) {
            LiveActivities.shared.endLeftovers()
            NotificationCenter.default.addObserver(forName: UIApplication.willTerminateNotification, object: nil, queue: .main) { _ in
                LiveActivities.shared.endRunBeforeExit()
            }
        }
        LolloSurfaces.shared.install(host: self)
    }

    /// The app came to the front: a rest that ran out while it was suspended ends.
    func appBecameActive() {
        if #available(iOS 16.2, *) {
            LiveActivities.shared.endFinishedRest()
        }
    }

    func publishWidget(json: String) {
        guard let url = SharedContainer.payloadURL else {
            NSLog("lollo: no App Group container; the widgets show \"Open lollo to update\"")
            return
        }
        do {
            try Data(json.utf8).write(to: url, options: .atomic)
        } catch {
            NSLog("lollo: widget payload not written: \(error)")
            return
        }
        WidgetCenter.shared.reloadAllTimelines()
        if #available(iOS 18.0, *) {
            ControlCenter.shared.reloadAllControls()
        }
    }

    func updateRunActivity(json: String) {
        if #available(iOS 16.2, *), let run = decode(RunLive.self, json) {
            LiveActivities.shared.showRun(run)
        }
    }

    func endRunActivity() {
        if #available(iOS 16.2, *) {
            LiveActivities.shared.endRun()
        }
    }

    func updateRestActivity(json: String) {
        if #available(iOS 16.2, *), let rest = decode(RestLive.self, json) {
            LiveActivities.shared.showRest(rest)
        }
    }

    func endRestActivity() {
        if #available(iOS 16.2, *) {
            LiveActivities.shared.endRest()
        }
    }

    private func decode<T: Decodable>(_ type: T.Type, _ json: String) -> T? {
        do {
            return try JSONDecoder().decode(type, from: Data(json.utf8))
        } catch {
            NSLog("lollo: activity content not read: \(error)")
            return nil
        }
    }
}

/// The run's and the rest's Live Activities: started while the app is in front
/// (a run starts from the tracker, a rest from the set loop), updated from the
/// app, ended with the run or the rest. No push updates: a free Apple Account has
/// no push entitlement.
@available(iOS 16.2, *)
final class LiveActivities {
    static let shared = LiveActivities()

    private typealias LolloActivity = Activity<LolloActivityAttributes>

    /// How long a run frame holds without an update. The activity outlives the
    /// app's process and its timer text counts on by itself, so past this it says
    /// that tracking may have stopped.
    private static let runStaleAfter: TimeInterval = 180

    /// How often an unchanged frame is sent again with a later stale date: a paused
    /// run or a runner standing still changes nothing for minutes.
    private static let runRefreshInterval: TimeInterval = 60

    private var run: LolloActivity?
    private var lastRun: RunLive?
    private var lastAnchor: Date?
    private var runRefresh: Timer?
    private var rest: LolloActivity?
    private var restEnd: Date?
    private var restEndWork: DispatchWorkItem?

    /// End the activities a previous run of the app left behind (it was ended by
    /// the system or crashed): a resumed run or rest starts its own.
    func endLeftovers() {
        let leftovers = LolloActivity.activities
        Task {
            for activity in leftovers {
                await activity.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    func showRun(_ frame: RunLive) {
        let anchor = Date().addingTimeInterval(-Double(frame.movingSec))
        // The timer text counts the moving time on its own: an update only for
        // what it can't show, or when the moving time stood still (or the clock
        // jumped) by more than a second.
        if let last = lastRun, let lastAnchor, last.withoutClock == frame.withoutClock,
           !frame.recording || abs(anchor.timeIntervalSince(lastAnchor)) < 1.5 {
            return
        }
        lastRun = frame
        lastAnchor = anchor
        let content = runContent(frame, anchor: anchor)
        if let run {
            Task { await run.update(content) }
        } else {
            run = request(content)
        }
        if runRefresh == nil {
            // The app's main run loop runs for as long as the run's location stream
            // keeps the app alive, and stops with it.
            runRefresh = Timer.scheduledTimer(withTimeInterval: Self.runRefreshInterval, repeats: true) { [weak self] _ in
                self?.refreshRun()
            }
        }
    }

    private func refreshRun() {
        guard let run, let lastRun, let lastAnchor else { return }
        let content = runContent(lastRun, anchor: lastAnchor)
        Task { await run.update(content) }
    }

    private func runContent(_ frame: RunLive, anchor: Date) -> ActivityContent<LolloActivityAttributes.ContentState> {
        ActivityContent(
            state: LolloActivityAttributes.ContentState(run: frame, runAnchor: anchor, rest: nil),
            staleDate: Date().addingTimeInterval(Self.runStaleAfter)
        )
    }

    /// The process is about to exit while a run records: end its activity, waiting
    /// for the system to take the end, since no task runs after this returns. The
    /// rest's stays, its countdown needs no app. A kill that sends no notification
    /// leaves the run's activity to its stale date.
    func endRunBeforeExit() {
        guard let activity = run else { return }
        run = nil
        let ended = DispatchSemaphore(value: 0)
        Task.detached {
            await activity.end(nil, dismissalPolicy: .immediate)
            ended.signal()
        }
        _ = ended.wait(timeout: .now() + 1)
    }

    func endRun() {
        runRefresh?.invalidate()
        runRefresh = nil
        lastRun = nil
        lastAnchor = nil
        guard let activity = run else { return }
        run = nil
        Task { await activity.end(nil, dismissalPolicy: .immediate) }
    }

    /// Show [frame]'s rest; it reads "Rest done" from its end (its stale date) and
    /// is ended at the end while the app runs, or when it next comes to the front.
    func showRest(_ frame: RestLive) {
        guard frame.end > Date() else {
            endRest()
            return
        }
        let content = ActivityContent(state: LolloActivityAttributes.ContentState(run: nil, runAnchor: nil, rest: frame), staleDate: frame.end)
        if let rest {
            Task { await rest.update(content) }
        } else {
            rest = request(content)
        }
        restEnd = frame.end
        restEndWork?.cancel()
        let work = DispatchWorkItem { [weak self] in self?.endFinishedRest() }
        restEndWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + frame.end.timeIntervalSinceNow, execute: work)
    }

    func endRest() {
        restEndWork?.cancel()
        restEndWork = nil
        restEnd = nil
        guard let activity = rest else { return }
        rest = nil
        Task { await activity.end(nil, dismissalPolicy: .immediate) }
    }

    /// End the rest's activity once its countdown is over (Android takes the
    /// countdown notification down at the rest end; the rest-done alert follows).
    func endFinishedRest() {
        if let restEnd, restEnd <= Date() {
            endRest()
        }
    }

    private func request(_ content: ActivityContent<LolloActivityAttributes.ContentState>) -> LolloActivity? {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return nil }
        do {
            return try LolloActivity.request(attributes: LolloActivityAttributes(), content: content, pushType: nil)
        } catch {
            NSLog("lollo: Live Activity not started: \(error)")
            return nil
        }
    }
}
