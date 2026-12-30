import SwiftUI
import UserNotifications

struct Entry: Identifiable, Codable {
    var id: String { name }
    var name: String
    var seconds: Int
}

final class Store: ObservableObject {
    @Published var entries: [Entry] = []
    @Published var runningName: String? = nil
    @Published var sessionSeconds: Int = 0 {
        didSet {
            if runningName != nil, sessionSeconds > 0 {
                add(name: runningName!, seconds: 1, silent: true)
            }
        }
    }
    private var timer: Timer?
    private let keyPrefix = "apptoday_"
    private var dayKey: String { dayKeyNow() }
    private var warnedLevels = Set<Int>()

    init() {
        load()
        let center = UNUserNotificationCenter.current()
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    private func dayKeyNow() -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.locale = Locale(identifier: "en_US_POSIX")
        return f.string(from: Date())
    }

    private func storageKey() -> String { keyPrefix + dayKey }

    func load() {
        if let data = UserDefaults.standard.data(forKey: storageKey()),
           let decoded = try? JSONDecoder().decode([Entry].self, from: data) {
            entries = decoded.sorted { $0.seconds > $1.seconds }
        }
    }

    func save() {
        if let data = try? JSONEncoder().encode(entries) {
            UserDefaults.standard.set(data, forKey: storageKey())
        }
    }

    func add(name: String, seconds: Int, silent: Bool = false) {
        if let i = entries.firstIndex(where: { $0.name == name }) {
            entries[i].seconds += seconds
        } else {
            entries.append(Entry(name: name, seconds: seconds))
        }
        if !silent { entries.sort { $0.seconds > $1.seconds } }
        save()
    }

    func total(for name: String) -> Int {
        entries.first(where: { $0.name == name })?.seconds ?? 0
    }

    func start(name: String) {
        stop()
        runningName = name
        sessionSeconds = 0
        warnedLevels = []
        timer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self = self, let name = self.runningName else { return }
            self.sessionSeconds += 1
            self.entries.sort { $0.seconds > $1.seconds }
            self.checkWarnings(name: name, total: self.total(for: name))
        }
    }

    func stop() {
        timer?.invalidate(); timer = nil
        runningName = nil; sessionSeconds = 0
    }

    private func checkWarnings(name: String, total: Int) {
        let levels: [(Int, String)] = [
            (3600, "1 hour in \(name) today"),
            (7200, "2 hours in \(name) today"),
            (18000, "5 hours in \(name) today. Time to take a break.")
        ]
        for (threshold, msg) in levels where total >= threshold && !warnedLevels.contains(threshold) {
            warnedLevels.insert(threshold)
            let content = UNMutableNotificationContent()
            content.title = "AppTime Widget"
            content.body = msg
            content.sound = .default
            let req = UNNotificationRequest(identifier: "warn-\(threshold)", content: content, trigger: nil)
            UNUserNotificationCenter.current().add(req)
        }
    }

    func resetToday() {
        entries = []
        UserDefaults.standard.removeObject(forKey: storageKey())
        stop()
    }

    static func fmt(_ sec: Int) -> String {
        if sec < 60 { return "\(sec)s" }
        let h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60
        return h > 0 ? "\(h)h \(m)m" : "\(m)m \(s < 10 ? "0" : "")\(s)s"
    }

    static func clock(_ sec: Int) -> String {
        String(format: "%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
    }

    static func warnColor(_ sec: Int) -> Color {
        if sec >= 18000 { return .red }
        if sec >= 7200 { return .orange }
        if sec >= 3600 { return .yellow }
        return .white
    }
}

struct ContentView: View {
    @StateObject private var store = Store()
    @State private var newName: String = ""
    private let presets = ["Instagram", "WhatsApp", "YouTube", "Facebook", "X (Twitter)", "Telegram"]

    var body: some View {
        NavigationView {
            List {
                Section(header: Text("Start timing an app")) {
                    Text("iOS does not let any app float over other apps or see which app you opened, so tap Start here when you open that app, and Stop when you leave. Totals are kept for today.")
                        .font(.footnote).foregroundColor(.secondary)
                    ForEach(presets, id: \.self) { name in
                        HStack {
                            Text(name)
                            Spacer()
                            Text(Store.fmt(store.total(for: name)))
                                .foregroundColor(Store.warnColor(store.total(for: name)))
                            if store.runningName == name {
                                Text("+\(Store.clock(store.sessionSeconds))")
                                    .font(.caption).foregroundColor(.green)
                                Button("Stop") { store.stop() }
                            } else {
                                Button("Start") { store.start(name: name) }
                            }
                        }
                    }
                    HStack {
                        TextField("Other app name", text: $newName)
                        Button("Start") {
                            let n = newName.trimmingCharacters(in: .whitespaces)
                            if !n.isEmpty { store.start(name: n); newName = "" }
                        }
                    }
                }
                Section(header: Text("Today")) {
                    if store.entries.isEmpty {
                        Text("Nothing counted yet today.").foregroundColor(.secondary)
                    }
                    ForEach(store.entries) { e in
                        HStack {
                            Text(e.name)
                            Spacer()
                            Text(Store.fmt(e.seconds))
                                .foregroundColor(Store.warnColor(e.seconds)).bold()
                            Text(Store.clock(e.seconds)).font(.caption).foregroundColor(.secondary)
                        }
                    }
                    Button("Reset today's counts", role: .destructive) { store.resetToday() }
                }
            }
            .navigationTitle("AppTime Widget")
        }
    }
}
