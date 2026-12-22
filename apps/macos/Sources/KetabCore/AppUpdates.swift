import CryptoKit
import Foundation

/// A newer version of this app: its file in our latest release, and what is new (English and Farsi).
public struct AppUpdate: Sendable, Equatable {
    public let version: String
    public let release: String
    public let file: String
    public let size: Int64
    public let sha256: String
    public let news: [String: String]

    /// The file in that release (never one the list could point elsewhere).
    public var url: URL { URL(string: "\(AppUpdates.releases)download/\(release)/\(file)")! }
    public var page: URL { URL(string: "\(AppUpdates.releases)tag/\(release)")! }
}

/// The app's own updates (ADR 0013), the same in every app: `apps.json` of our latest release says which version it
/// carries. The list counts only with our signature (`apps.json.sig`), made with a key that is not on GitHub. Only
/// looked at when the user asks, or weekly if they turned that on; nothing about the user is sent.
public struct AppUpdates {
    public static let releases = "https://github.com/saeid-h/ketab-ocr-apps/releases/"
    /// The public half of the update key (ECDSA P-256), the same in every app; see docs/releasing.md.
    private static let ourKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEY45S2sWhU4ALJRyHGqo/IpRclnkv"
        + "KzobcV/NFSG7IotidXfcUPn5X9Xv56ZQFrc6iWrZB8kNnIADJQyOBBfSVQ=="
    let platform: String
    let kind: String
    let appVersion: String

    /// Fetches a URL. Replaced in tests.
    public var get: (String) throws -> Data = ModelUpdates.defaultGet

    /// Whose signature the list must have (its public key, DER). Replaced in tests.
    var key = Data(base64Encoded: ourKey)!

    /// - Parameter kind: this device's kind of file ("arm64", "any")
    public init(platform: String, kind: String, appVersion: String) {
        self.platform = platform; self.kind = kind; self.appVersion = appVersion
    }

    /// The newer version, or nil when this is the newest. Throws when the list can't be read or isn't signed by us.
    public func check() throws -> AppUpdate? {
        let data = try get(ModelUpdates.listURL + "apps.json")
        let signature = try get(ModelUpdates.listURL + "apps.json.sig")
        guard let ours = try? P256.Signing.ECDSASignature(derRepresentation: signature),
              try P256.Signing.PublicKey(derRepresentation: key).isValidSignature(ours, for: data)
        else { throw ModelUpdateError.badList }
        guard let list = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              list["schema"] as? Int == 1, let release = list["release"] as? String,
              let news = list["news"] as? [String: String],
              let app = (list["apps"] as? [String: Any])?[platform] as? [String: Any],
              let version = app["version"] as? String, let files = app["files"] as? [String: [String: Any]]
        else { throw ModelUpdateError.badList }
        guard ModelUpdates.compareVersions(version, appVersion) > 0, let file = files[kind] else { return nil }
        guard let name = file["name"] as? String, let size = (file["size"] as? NSNumber)?.int64Value,
              let sha = file["sha256"] as? String, Self.safe(release), Self.safe(name)
        else { throw ModelUpdateError.badList }
        return AppUpdate(version: version, release: release, file: name, size: size, sha256: sha, news: news)
    }

    private static func safe(_ name: String) -> Bool {
        name.range(of: "\\A[A-Za-z0-9_][A-Za-z0-9._-]*\\z", options: .regularExpression) != nil
    }
}
