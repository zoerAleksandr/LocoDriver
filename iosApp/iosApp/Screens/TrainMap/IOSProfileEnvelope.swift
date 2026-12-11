import CryptoKit
import Foundation

@available(iOS 17.0, macOS 14.0, *)
enum IOSProfileEnvelope {
    struct InvalidEnvelope: Error {}

    static func open<K: HPKEDiffieHellmanPrivateKey>(_ blob: Data, with key: K,
                                                                 account: String, section: String, version: Int) throws -> Data {
        let headerSize = 4 + 65
        guard blob.count >= headerSize + 16, blob.prefix(4) == Data("LIP1".utf8) else { throw InvalidEnvelope() }
        let context = Data(["loco-ios-envelope-v1", account, section, String(version)].joined(separator: "\n").utf8)
        let suite = HPKE.Ciphersuite(kem: .P256_HKDF_SHA256, kdf: .HKDF_SHA256, aead: .AES_GCM_256)
        var receiver = try HPKE.Recipient(privateKey: key, ciphersuite: suite, info: context,
                                           encapsulatedKey: Data(blob.dropFirst(4).prefix(65)))
        return try receiver.open(Data(blob.dropFirst(headerSize)))
    }

}
