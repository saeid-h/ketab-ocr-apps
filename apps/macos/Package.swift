// swift-tools-version: 6.0
// Ketab OCR for macOS. Build: `uv run tools/fetch_native.py` once (ONNX Runtime, PDFium), then `swift build`.
import Foundation
import PackageDescription

let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().path
// the app bundle keeps the libraries in Contents/Frameworks; `swift run` and `swift test` use them where they are
let rpaths = ["@executable_path/../Frameworks", "\(root)/vendor/onnxruntime/lib", "\(root)/vendor/pdfium/lib"]
    .flatMap { ["-Xlinker", "-rpath", "-Xlinker", $0] }

let package = Package(
    name: "KetabOCR",
    platforms: [.macOS(.v14)],
    targets: [
        .target(
            name: "COnnxRuntime",
            cSettings: [.unsafeFlags(["-I\(root)/vendor/onnxruntime/include"])],
            linkerSettings: [.unsafeFlags(["-L\(root)/vendor/onnxruntime/lib", "-lonnxruntime"] + rpaths)]
        ),
        .target(
            name: "CPdfium",
            cSettings: [.unsafeFlags(["-I\(root)/vendor/pdfium/include"])],
            linkerSettings: [.unsafeFlags(["-L\(root)/vendor/pdfium/lib", "-lpdfium"])]
        ),
        .target(
            name: "KetabCore",
            dependencies: ["COnnxRuntime", "CPdfium"],
            swiftSettings: [.unsafeFlags(["-Xcc", "-I\(root)/vendor/onnxruntime/include", "-Xcc", "-I\(root)/vendor/pdfium/include"])]
        ),
        .executableTarget(
            name: "KetabOCR",
            dependencies: ["KetabCore"],
            swiftSettings: [.unsafeFlags(["-Xcc", "-I\(root)/vendor/onnxruntime/include", "-Xcc", "-I\(root)/vendor/pdfium/include"])]
        ),
        .testTarget(
            name: "KetabCoreTests",
            dependencies: ["KetabCore"],
            exclude: ["Fixtures"],  // read from the source folder
            swiftSettings: [.unsafeFlags(["-Xcc", "-I\(root)/vendor/onnxruntime/include", "-Xcc", "-I\(root)/vendor/pdfium/include"])]
        ),
    ]
)
