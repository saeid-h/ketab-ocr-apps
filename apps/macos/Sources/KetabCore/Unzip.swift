import Compression
import Foundation

/// Reads a zip file (the book model pack): its entries from the central directory, each stored or deflated, written
/// out in chunks so a 170 MB model never sits in memory. No zip64, no encryption: the pack needs neither.
public enum Unzip {
    public struct Entry: Sendable {
        public let name: String
        let method: UInt16
        let compressedSize: Int
        public let size: Int
        let headerOffset: Int
    }

    public struct BadZip: Error, CustomStringConvertible {
        public let description: String
    }

    private static func u16(_ d: Data, _ at: Int) -> Int { Int(d[d.startIndex + at]) | Int(d[d.startIndex + at + 1]) << 8 }
    private static func u32(_ d: Data, _ at: Int) -> Int { u16(d, at) | u16(d, at + 2) << 16 }

    private static func read(_ h: FileHandle, at offset: Int, _ count: Int) throws -> Data {
        try h.seek(toOffset: UInt64(offset))
        guard let d = try h.read(upToCount: count), d.count == count else { throw BadZip(description: "the zip file is cut short") }
        return d
    }

    public static func entries(_ url: URL) throws -> [Entry] {
        let h = try FileHandle(forReadingFrom: url)
        defer { try? h.close() }
        let size = Int(try h.seekToEnd())
        // the end-of-central-directory record: 22 bytes and a comment of up to 64 KB
        let tailSize = min(size, 22 + 65535)
        let tail = try read(h, at: size - tailSize, tailSize)
        guard let end = stride(from: tailSize - 22, through: 0, by: -1).first(where: { u32(tail, $0) == 0x0605_4B50 }) else {
            throw BadZip(description: "not a zip file")
        }
        let count = u16(tail, end + 10)
        let dirSize = u32(tail, end + 12)
        let dirOffset = u32(tail, end + 16)
        let dir = try read(h, at: dirOffset, dirSize)
        var out: [Entry] = []
        var p = 0
        for _ in 0..<count {
            guard p + 46 <= dir.count, u32(dir, p) == 0x0201_4B50 else { throw BadZip(description: "bad central directory") }
            let nameLength = u16(dir, p + 28)
            let extra = u16(dir, p + 30)
            let comment = u16(dir, p + 32)
            guard p + 46 + nameLength <= dir.count else { throw BadZip(description: "bad central directory") }
            let name = String(decoding: dir[(dir.startIndex + p + 46)..<(dir.startIndex + p + 46 + nameLength)], as: UTF8.self)
            out.append(Entry(name: name, method: UInt16(u16(dir, p + 10)), compressedSize: u32(dir, p + 20), size: u32(dir, p + 24),
                             headerOffset: u32(dir, p + 42)))
            p += 46 + nameLength + extra + comment
        }
        return out
    }

    /// Writes the entry's contents to `destination`.
    public static func extract(_ url: URL, _ entry: Entry, to destination: URL) throws {
        let h = try FileHandle(forReadingFrom: url)
        defer { try? h.close() }
        let local = try read(h, at: entry.headerOffset, 30)
        guard u32(local, 0) == 0x0403_4B50 else { throw BadZip(description: "bad local header for \(entry.name)") }
        try h.seek(toOffset: UInt64(entry.headerOffset + 30 + u16(local, 26) + u16(local, 28)))
        FileManager.default.createFile(atPath: destination.path, contents: nil)
        let out = try FileHandle(forWritingTo: destination)
        defer { try? out.close() }
        var remaining = entry.compressedSize
        let chunk = 1 << 20
        func next() throws -> Data {
            guard let d = try h.read(upToCount: min(chunk, remaining)), !d.isEmpty else { throw BadZip(description: "\(entry.name) is cut short") }
            remaining -= d.count
            return d
        }
        switch entry.method {
        case 0:
            while remaining > 0 { out.write(try next()) }
        case 8:
            try inflate(next, remaining: { remaining }, to: out)
        default:
            throw BadZip(description: "\(entry.name): compression method \(entry.method)")
        }
    }

    /// Raw DEFLATE (Apple's COMPRESSION_ZLIB) from `next` chunks to `out`.
    private static func inflate(_ next: () throws -> Data, remaining: () -> Int, to out: FileHandle) throws {
        let stream = UnsafeMutablePointer<compression_stream>.allocate(capacity: 1)
        defer { stream.deallocate() }
        guard compression_stream_init(stream, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB) == COMPRESSION_STATUS_OK else {
            throw BadZip(description: "inflate failed to start")
        }
        defer { compression_stream_destroy(stream) }
        let size = 1 << 20
        let dst = UnsafeMutablePointer<UInt8>.allocate(capacity: size)
        defer { dst.deallocate() }
        var input = Data()
        var consumed = 0
        stream.pointee.src_size = 0
        while true {
            if stream.pointee.src_size == 0 && remaining() > 0 {
                input = try next()
                consumed = 0
            }
            let finish = remaining() == 0
            let status: compression_status = input.withUnsafeBytes { raw in
                let base = raw.bindMemory(to: UInt8.self).baseAddress!
                stream.pointee.src_ptr = base + consumed
                stream.pointee.src_size = input.count - consumed
                stream.pointee.dst_ptr = dst
                stream.pointee.dst_size = size
                let s = compression_stream_process(stream, finish ? Int32(COMPRESSION_STREAM_FINALIZE.rawValue) : 0)
                consumed = input.count - stream.pointee.src_size
                return s
            }
            let produced = size - stream.pointee.dst_size
            if produced > 0 { out.write(Data(bytes: dst, count: produced)) }
            if status == COMPRESSION_STATUS_END { return }
            if status == COMPRESSION_STATUS_ERROR { throw BadZip(description: "the compressed data is damaged") }
            if finish && produced == 0 && stream.pointee.src_size == 0 { throw BadZip(description: "the compressed data ends early") }
        }
    }
}
