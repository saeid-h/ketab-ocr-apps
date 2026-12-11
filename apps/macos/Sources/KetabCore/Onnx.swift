// A small Swift wrapper over ONNX Runtime's C API: sessions, float/int64 tensors, metadata.
import COnnxRuntime
import Foundation

struct OnnxError: Error, CustomStringConvertible {
    let description: String
}

final class Onnx: @unchecked Sendable {
    static let shared = Onnx()
    let api: OrtApi
    let env: OpaquePointer

    private init() {
        api = OrtGetApiBase().pointee.GetApi(UInt32(ORT_API_VERSION))!.pointee
        var e: OpaquePointer?
        let status = api.CreateEnv(ORT_LOGGING_LEVEL_ERROR, "ketab", &e)
        precondition(status == nil, "ONNX Runtime did not start")
        env = e!
        // the apps send nothing: some ONNX Runtime builds (the iOS one from NuGet) carry Microsoft's telemetry
        if let s = api.DisableTelemetryEvents(env) { api.ReleaseStatus(s) }
    }

    func check(_ status: OpaquePointer?) throws {
        guard let status else { return }
        let message = String(cString: api.GetErrorMessage(status)!)
        api.ReleaseStatus(status)
        throw OnnxError(description: message)
    }
}

/// One model, run on the CPU.
public final class OnnxSession: @unchecked Sendable {
    let ort = Onnx.shared
    let session: OpaquePointer
    public let inputNames: [String]
    public let outputNames: [String]
    private let lock = NSLock()

    /// Keeps each session's memory near its weights, for phones (the iOS app sets it once at start, as the Android app
    /// does): no arena that keeps its peak, no memory pattern, no second (pre-packed) copy of the weights. The results
    /// are the same; a page takes a little longer.
    nonisolated(unsafe) public static var lowMemory = false

    public init(model: Data, threads: Int = 0) throws {
        let ort = Onnx.shared
        let api = ort.api
        var options: OpaquePointer?
        try ort.check(api.CreateSessionOptions(&options))
        defer { api.ReleaseSessionOptions(options) }
        if threads > 0 { try ort.check(api.SetIntraOpNumThreads(options, Int32(threads))) }
        try ort.check(api.SetSessionGraphOptimizationLevel(options, ORT_ENABLE_ALL))
        if Self.lowMemory {
            try ort.check(api.DisableCpuMemArena(options))
            try ort.check(api.DisableMemPattern(options))
            try ort.check(api.AddSessionConfigEntry(options, "session.disable_prepacking", "1"))
        }
        var s: OpaquePointer?
        try model.withUnsafeBytes { bytes in
            try ort.check(api.CreateSessionFromArray(ort.env, bytes.baseAddress, bytes.count, options, &s))
        }
        let session = s!
        self.session = session
        var allocator: UnsafeMutablePointer<OrtAllocator>?
        try ort.check(api.GetAllocatorWithDefaultOptions(&allocator))
        func name(_ p: UnsafeMutablePointer<CChar>?) -> String {
            defer { _ = allocator!.pointee.Free(allocator, p) }
            return String(cString: p!)
        }
        var inputs = 0
        var outputs = 0
        try ort.check(api.SessionGetInputCount(session, &inputs))
        try ort.check(api.SessionGetOutputCount(session, &outputs))
        inputNames = try (0..<inputs).map { i in
            var p: UnsafeMutablePointer<CChar>?
            try ort.check(api.SessionGetInputName(session, i, allocator, &p))
            return name(p)
        }
        outputNames = try (0..<outputs).map { i in
            var p: UnsafeMutablePointer<CChar>?
            try ort.check(api.SessionGetOutputName(session, i, allocator, &p))
            return name(p)
        }
    }

    deinit { ort.api.ReleaseSession(session) }

    /// The model's custom metadata value for `key`, if any.
    public func metadata(_ key: String) throws -> String? {
        let api = ort.api
        var meta: OpaquePointer?
        try ort.check(api.SessionGetModelMetadata(session, &meta))
        defer { api.ReleaseModelMetadata(meta) }
        var allocator: UnsafeMutablePointer<OrtAllocator>?
        try ort.check(api.GetAllocatorWithDefaultOptions(&allocator))
        var value: UnsafeMutablePointer<CChar>?
        try ort.check(api.ModelMetadataLookupCustomMetadataMap(meta, allocator, key, &value))
        guard let value else { return nil }
        defer { _ = allocator!.pointee.Free(allocator, value) }
        return String(cString: value)
    }

    public enum Input {
        case float([Float], [Int64])
        case int64([Int64], [Int64])
    }

    /// One output: its shape and values (floats; int64 outputs are converted).
    public struct Output {
        public let shape: [Int]
        public let floats: [Float]
        public let int64s: [Int64]
    }

    /// Runs the model on named inputs; returns every output, in the model's order.
    public func run(_ inputs: [(String, Input)]) throws -> [Output] {
        let api = ort.api
        var memory: OpaquePointer?
        try ort.check(api.CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &memory))
        defer { api.ReleaseMemoryInfo(memory) }
        var values: [OpaquePointer?] = []
        var buffers: [UnsafeMutableRawBufferPointer] = []
        defer {
            values.forEach { api.ReleaseValue($0) }
            buffers.forEach { $0.deallocate() }
        }
        for (_, input) in inputs {
            var v: OpaquePointer?
            switch input {
            case let .float(data, shape):
                let buffer = UnsafeMutableRawBufferPointer.allocate(byteCount: max(1, data.count * 4), alignment: 16)
                data.withUnsafeBytes { buffer.copyMemory(from: $0) }
                buffers.append(buffer)
                try ort.check(api.CreateTensorWithDataAsOrtValue(memory, buffer.baseAddress, data.count * 4, shape, shape.count,
                                                                 ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &v))
            case let .int64(data, shape):
                let buffer = UnsafeMutableRawBufferPointer.allocate(byteCount: max(1, data.count * 8), alignment: 16)
                data.withUnsafeBytes { buffer.copyMemory(from: $0) }
                buffers.append(buffer)
                try ort.check(api.CreateTensorWithDataAsOrtValue(memory, buffer.baseAddress, data.count * 8, shape, shape.count,
                                                                 ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &v))
            }
            values.append(v)
        }
        var outputs = [OpaquePointer?](repeating: nil, count: outputNames.count)
        defer { outputs.forEach { api.ReleaseValue($0) } }
        let inNames = inputs.map { strdup($0.0) }
        let outNames = outputNames.map { strdup($0) }
        defer { (inNames + outNames).forEach { free($0) } }
        let inPtrs: [UnsafePointer<CChar>?] = inNames.map { UnsafePointer($0) }
        let outPtrs: [UnsafePointer<CChar>?] = outNames.map { UnsafePointer($0) }
        let valPtrs: [OpaquePointer?] = values
        try lock.withLock {
            try ort.check(api.Run(session, nil, inPtrs, valPtrs, inputs.count, outPtrs, outPtrs.count, &outputs))
        }
        return try outputs.map { value in
            var info: OpaquePointer?
            try ort.check(api.GetTensorTypeAndShape(value, &info))
            defer { api.ReleaseTensorTypeAndShapeInfo(info) }
            var rank = 0
            try ort.check(api.GetDimensionsCount(info, &rank))
            var dims = [Int64](repeating: 0, count: rank)
            try ort.check(api.GetDimensions(info, &dims, rank))
            var count = 0
            try ort.check(api.GetTensorShapeElementCount(info, &count))
            var type = ONNX_TENSOR_ELEMENT_DATA_TYPE_UNDEFINED
            try ort.check(api.GetTensorElementType(info, &type))
            var raw: UnsafeMutableRawPointer?
            try ort.check(api.GetTensorMutableData(value, &raw))
            let shape = dims.map(Int.init)
            switch type {
            case ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT:
                let p = raw!.bindMemory(to: Float.self, capacity: count)
                return Output(shape: shape, floats: Array(UnsafeBufferPointer(start: p, count: count)), int64s: [])
            case ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64:
                let p = raw!.bindMemory(to: Int64.self, capacity: count)
                return Output(shape: shape, floats: [], int64s: Array(UnsafeBufferPointer(start: p, count: count)))
            case ONNX_TENSOR_ELEMENT_DATA_TYPE_INT32:
                let p = raw!.bindMemory(to: Int32.self, capacity: count)
                return Output(shape: shape, floats: [], int64s: UnsafeBufferPointer(start: p, count: count).map(Int64.init))
            default:
                throw OnnxError(description: "unsupported output type \(type.rawValue)")
            }
        }
    }
}
