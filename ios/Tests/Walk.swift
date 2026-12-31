import XCTest

/// Walks through the app as a reader does and keeps pictures of what is on the screen.
final class Walk: XCTestCase {
    private let app = XCUIApplication()
    private var number = 0

    override func setUp() {
        continueAfterFailure = true
        app.launchArguments = ["-AppleLanguages", "(ru)", "-AppleLocale", "ru_RU"]
        app.launch()
    }

    /// The simulator shares the disk with the Mac, so the pictures go straight there.
    private func shot(_ name: String) {
        number += 1
        let folder = URL(fileURLWithPath: "/tmp/shots")
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let file = folder.appendingPathComponent(String(format: "%02d-%@.jpg", number, name))
        try? XCUIScreen.main.screenshot().image.jpegData(compressionQuality: 0.6)?.write(to: file)
    }

    private func find(_ text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@ OR placeholderValue CONTAINS[c] %@", text, text)).firstMatch
    }

    @discardableResult
    private func press(_ text: String, wait: TimeInterval = 8) -> Bool {
        let one = find(text)
        guard one.waitForExistence(timeout: wait) else {
            print("MISSING \(text)")
            shot("missing")
            return false
        }
        one.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        sleep(1)
        return true
    }

    private func tap(_ x: Double, _ y: Double) {
        app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y)).tap()
        sleep(1)
    }

    private func open(_ address: String) {
        press("Адрес или поиск")
        app.typeText(address + "\n")
    }

    func testWalk() {
        sleep(3)
        shot("start")
        press("Начать читать", wait: 30)
        shot("home")
        open("en.wikipedia.org/wiki/Cat")
        sleep(12)
        shot("page")
        press("Переводить слова по нажатию")
        tap(0.4, 0.6)
        sleep(4)
        shot("word")
        sleep(25)
        shot("word-later")
        tap(0.5, 0.2)
        press("Меню")
        shot("menu")
        press("Настройки")
        sleep(1)
        shot("settings")
        print(app.debugDescription)
    }
}
