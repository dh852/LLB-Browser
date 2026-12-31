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
        let file = folder.appendingPathComponent(String(format: "%@-%02d-%@.jpg", String(self.name.filter(\.isNumber)), number, name))
        try? XCUIScreen.main.screenshot().image.jpegData(compressionQuality: 0.6)?.write(to: file)
    }

    private func find(_ text: String) -> XCUIElement {
        let same = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", text)).firstMatch
        if same.exists { return same }
        return near(text)
    }

    private func near(_ text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@ OR placeholderValue CONTAINS[c] %@", text, text)).firstMatch
    }

    @discardableResult
    private func press(_ text: String, wait: TimeInterval = 8) -> Bool {
        guard near(text).waitForExistence(timeout: wait) else {
            print("MISSING \(self.name) \(text)")
            shot("missing")
            return false
        }
        find(text).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        sleep(1)
        return true
    }

    private func tap(_ x: Double, _ y: Double) {
        app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y)).tap()
        sleep(1)
    }

    private func open(_ address: String) {
        // On an open page the field shows its address instead.
        if find("Адрес или поиск").exists { press("Адрес или поиск") } else { tap(0.45, 0.095) }
        app.typeText(address + "\n")
    }

    /// The first start asks for the languages.
    private func begin() {
        sleep(2)
        if find("Начать читать").waitForExistence(timeout: 5) { press("Начать читать") }
    }

    private func site(_ page: String = "") {
        open("http://localhost:8099/" + page)
        sleep(5)
    }

    private func menu(_ item: String) {
        press("Меню")
        press(item)
        sleep(1)
    }

    private func swipeBack() {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.7, dy: 0.5)))
        sleep(2)
    }

    func test1Words() {
        sleep(2)
        shot("start")
        press("Начать читать", wait: 30)
        shot("home")
        site()
        sleep(20)
        press("Переводить слова по нажатию")
        for (x, name) in [(0.36, "fisherman"), (0.62, "looked")] {
            tap(x, 0.283)
            sleep(3)
            shot(name)
            tap(0.9, 0.2)
        }
        press("Переводить слова по нажатию")
        open("https://en.wikipedia.org/wiki/Cat")
        sleep(10)
        shot("wikipedia")
    }

    func test2Page() {
        begin()
        site()
        menu("Перевести страницу")
        sleep(5)
        shot("translating")
        sleep(12)
        shot("translated")
    }

    func test2Reading() {
        begin()
        site()
        menu("Читать вслух")
        sleep(6)
        shot("aloud")
    }

    func test9Book() {
        begin()
        site()
        press("Get the book")
        sleep(2)
        shot("save")
        press("Скачать", wait: 3)
        sleep(4)
        shot("saved")
        menu("Загрузки")
        shot("downloads")
        press("story", wait: 3)
        sleep(4)
        shot("book")
        tap(0.5, 0.5)
        shot("book-tap")
        app.swipeUp()
        sleep(1)
        shot("book-below")
        press("Переводить слова по нажатию")
        tap(0.5, 0.5)
        sleep(4)
        shot("book-word")
        press("Переводить слова по нажатию")
        menu("Мои книги")
        shot("books")
        press("The Harbour", wait: 3)
        sleep(3)
        shot("book-again")
        press("Вкладки")
        shot("tabs")
    }

    func test4Player() {
        begin()
        site("player.html")
        shot("video")
        tap(0.5, 0.35)
        sleep(3)
        shot("playing")
        tap(0.5, 0.35)
        sleep(1)
        shot("player-buttons")
    }

    func test5Tabs() {
        begin()
        site()
        press("Вкладки")
        shot("tabs")
        tap(0.59, 0.11)
        shot("private")
        tap(0.88, 0.91)
        shot("private-home")
        open("http://localhost:8099/")
        sleep(5)
        shot("private-page")
        menu("История")
        shot("history")
    }

    func test6Settings() {
        begin()
        menu("Настройки")
        shot("settings")
        for name in ["Голоса", "Приватность", "ИИ на компьютере", "Плеер"] {
            if press(name) {
                shot(name)
                swipeBack()
            }
        }
        shot("after-back")
    }

    func test7Ads() {
        begin()
        sleep(25)
        site("ads.html")
        shot("ads")
        press("Next page")
        sleep(3)
        shot("next")
        swipeBack()
        shot("swiped-back")
        menu("История")
        shot("history")
    }

    func test8Whole() {
        begin()
        site("player.html")
        tap(0.5, 0.35)
        sleep(6)
        tap(0.5, 0.35)
        tap(0.875, 0.463)
        sleep(3)
        shot("whole")
        tap(0.5, 0.5)
        sleep(1)
        shot("whole-buttons")
    }
}
