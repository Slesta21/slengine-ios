import SwiftUI
import UserNotifications

final class SlengineNotificationDelegate: NSObject, UNUserNotificationCenterDelegate {
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        return [.banner, .sound, .list]
    }
}

@main
struct SlengineApp: App {
    private let notificationDelegate = SlengineNotificationDelegate()
    @StateObject private var viewModel = SlengineViewModel()
    @Environment(\.scenePhase) private var scenePhase

    init() {
        UNUserNotificationCenter.current().delegate = notificationDelegate
    }

    var body: some Scene {
        WindowGroup {
            #if targetEnvironment(simulator)
            if DemoShots.isActive {
                Color.black.task { await DemoShots.run() }
            } else {
                app
            }
            #else
            app
            #endif
        }
    }

    private var app: some View {
        ContentView()
            .environmentObject(viewModel)
            .preferredColorScheme(.dark)
            .task {
                await viewModel.bootstrap()
            }
            .onChange(of: scenePhase) { _, newPhase in
                if newPhase == .active {
                    viewModel.ensureLiveBridgeHealthy()
                }
            }
    }
}
