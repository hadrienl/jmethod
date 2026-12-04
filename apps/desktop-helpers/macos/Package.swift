// swift-tools-version:6.0
// Auxiliaire de connexion ENT de l'app ordinateur (macOS) : voir ../README.md et native/shared/ent-login.md.
import PackageDescription

let package = Package(
    name: "jmethod-ent-login",
    // L'app (JDK 21 embarqué par jpackage) démarre à partir de macOS 11 ; la session conservée
    // (`WKWebsiteDataStore(forIdentifier:)`) demande macOS 14, voir `WebSession.swift`.
    platforms: [.macOS(.v11)],
    products: [
        .executable(name: "jmethod-ent-login", targets: ["jmethod-ent-login"]),
    ],
    targets: [
        // Contrôles purs (configuration, messages, lignes de sortie), testés sur ../vectors.json.
        .target(name: "EntLoginCore"),
        .executableTarget(name: "jmethod-ent-login", dependencies: ["EntLoginCore"]),
        .testTarget(name: "EntLoginCoreTests", dependencies: ["EntLoginCore"]),
    ]
)
