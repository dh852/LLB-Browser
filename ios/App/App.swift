import MLKitCommon
import MLKitTranslate
import Shared
import SwiftUI
import UIKit

@main
struct ReaderApp: SwiftUI.App {
    var body: some SwiftUI.Scene {
        WindowGroup {
            Screens().ignoresSafeArea().onOpenURL { MainKt.openAddress(url: $0) }
        }
    }
}

private struct Screens: UIViewControllerRepresentable {
    func makeUIViewController(context: UIViewControllerRepresentableContext<Screens>) -> RootController { RootController() }
    func updateUIViewController(_ controller: RootController, context: UIViewControllerRepresentableContext<Screens>) {}
}

/// Holds the screens and tells the system how its bars should look.
final class RootController: UIViewController {
    private var isDark = false
    private var isWhole = false
    private var isTurned = false
    private lazy var host = PhoneHost(root: self)

    override func viewDidLoad() {
        super.viewDidLoad()
        let screens = MainKt.startApp(host: host)
        addChild(screens)
        screens.view.frame = view.bounds
        screens.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(screens.view)
        screens.didMove(toParent: self)
        let edge = UIScreenEdgePanGestureRecognizer(target: self, action: #selector(onEdge))
        edge.edges = .left
        view.addGestureRecognizer(edge)
    }

    @objc private func onEdge(_ finger: UIScreenEdgePanGestureRecognizer) {
        if finger.state == .ended { MainKt.goBack() }
    }

    func showBars(isDark: Bool, isWhole: Bool) {
        self.isDark = isDark
        self.isWhole = isWhole
        setNeedsStatusBarAppearanceUpdate()
        setNeedsUpdateOfHomeIndicatorAutoHidden()
    }

    func turn(_ on: Bool) {
        guard on != isTurned else { return }
        isTurned = on
        setNeedsUpdateOfSupportedInterfaceOrientations()
        view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: supportedInterfaceOrientations)) { _ in }
    }

    // The screens inside have their own opinion about the bars, which does not count.
    override var childForStatusBarStyle: UIViewController? { nil }
    override var childForStatusBarHidden: UIViewController? { nil }
    override var childForHomeIndicatorAutoHidden: UIViewController? { nil }
    override var prefersStatusBarHidden: Bool { isWhole }
    override var prefersHomeIndicatorAutoHidden: Bool { isWhole }
    override var preferredStatusBarStyle: UIStatusBarStyle { isDark || isWhole ? .lightContent : .darkContent }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { isTurned ? .landscape : .allButUpsideDown }
}

/// What the shared part of the app asks the Swift part for.
final class PhoneHost: Host {
    private weak var root: RootController?
    /// The last ones used come last. A page can need several, and opening one takes time.
    private var open: [(name: String, translator: MLKitTranslate.Translator)] = []

    init(root: RootController) { self.root = root }

    func showBars(isDark: Bool, isWhole: Bool) { root?.showBars(isDark: isDark, isWhole: isWhole) }

    func turn(on: Bool) { root?.turn(on) }

    func prepare(from: String, to: String, done: @escaping (KotlinBoolean) -> Void) {
        guard let translator = translator(from, to) else { return done(false) }
        load(translator) { done(KotlinBoolean(bool: $0)) }
    }

    func translate(text: String, from: String, to: String, done: @escaping (String?) -> Void) {
        guard let translator = translator(from, to) else { return done(nil) }
        load(translator) { isReady in
            guard isReady else { return done(nil) }
            translator.translate(text) { result, problem in
                if let problem { NSLog("Translator: %@", String(describing: problem)) }
                done(result)
            }
        }
    }

    private func load(_ translator: MLKitTranslate.Translator, done: @escaping (Bool) -> Void) {
        let conditions = ModelDownloadConditions(allowsCellularAccess: true, allowsBackgroundDownloading: true)
        translator.downloadModelIfNeeded(with: conditions) { problem in
            if let problem { NSLog("Translator: %@", String(describing: problem)) }
            done(problem == nil)
        }
    }

    private func translator(_ from: String, _ to: String) -> MLKitTranslate.Translator? {
        let name = "\(from)-\(to)"
        if let place = open.firstIndex(where: { $0.name == name }) {
            open.append(open.remove(at: place))
            return open.last?.translator
        }
        let known = TranslateLanguage.allLanguages()
        let source = TranslateLanguage(rawValue: from), target = TranslateLanguage(rawValue: to)
        guard known.contains(source), known.contains(target) else { return nil }
        if open.count >= 6 { open.removeFirst() }
        let translator = MLKitTranslate.Translator.translator(options: TranslatorOptions(sourceLanguage: source, targetLanguage: target))
        open.append((name, translator))
        return translator
    }
}

/// The translator's library names a class of the camera part of ML Kit, which this app does not have and never reaches.
@objc(MLKVision3DPoint) public class CameraPoint: NSObject {}
