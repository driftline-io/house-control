import AVFoundation
import SwiftUI
import UIKit

/// Native camera QR code scanner sheet backed by AVFoundation `AVCaptureMetadataOutput`
/// (zero third-party libraries or binary bloat).
struct QrScannerSheet: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let title: String
    let subtitle: String
    let onScanned: (String) -> Void

    @State private var permissionDenied = false
    @State private var cameraUnavailable = false

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()

                if cameraUnavailable {
                    VStack(spacing: 12) {
                        Image(systemName: "camera.fill")
                            .font(.system(size: 36))
                            .foregroundStyle(.white.opacity(0.6))
                        Text("Camera unavailable on this device")
                            .font(WcFont.title)
                            .foregroundStyle(.white)
                        Text("Paste your Home Assistant URL or pairing link in Setup instead.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(.white.opacity(0.72))
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                } else if permissionDenied {
                    VStack(spacing: 12) {
                        Image(systemName: "lock.shield.fill")
                            .font(.system(size: 36))
                            .foregroundStyle(t.amber)
                        Text("Camera permission needed")
                            .font(WcFont.title)
                            .foregroundStyle(.white)
                        Text("Allow Camera access in Settings -> House Control to scan setup QR codes.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(.white.opacity(0.72))
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                } else {
                    QrCameraCaptureView(
                        onCodeScanned: { code in
                            Haptics.success()
                            onScanned(code)
                            dismiss()
                        },
                        onError: { denied in
                            if denied { permissionDenied = true } else { cameraUnavailable = true }
                        }
                    )
                    .ignoresSafeArea()

                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .strokeBorder(t.accent, lineWidth: 3)
                        .frame(width: 240, height: 240)
                        .shadow(color: t.accent.opacity(0.45), radius: 12)
                }

                VStack {
                    Spacer()
                    Text(subtitle)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(Capsule().fill(.black.opacity(0.72)))
                        .padding(.bottom, 28)
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
    }
}

@MainActor
private struct QrCameraCaptureView: UIViewControllerRepresentable {
    let onCodeScanned: (String) -> Void
    let onError: (Bool) -> Void

    func makeUIViewController(context: Context) -> QrCaptureViewController {
        let vc = QrCaptureViewController()
        vc.onCodeScanned = onCodeScanned
        vc.onError = onError
        return vc
    }

    func updateUIViewController(_ uiViewController: QrCaptureViewController, context: Context) {}
}

private final class QrCaptureViewController: UIViewController, @preconcurrency AVCaptureMetadataOutputObjectsDelegate {
    var onCodeScanned: ((String) -> Void)?
    var onError: ((Bool) -> Void)?

    private let session = AVCaptureSession()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var delivered = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configureSession()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                Task { @MainActor [weak self] in
                    if granted { self?.configureSession() } else { self?.onError?(true) }
                }
            }
        default:
            onError?(true)
        }
    }

    private func configureSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            onError?(false)
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            onError?(false)
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        if output.availableMetadataObjectTypes.contains(.qr) {
            output.metadataObjectTypes = [.qr]
        }
        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            self?.session.startRunning()
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        if session.isRunning {
            DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                self?.session.stopRunning()
            }
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard !delivered,
              let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let raw = obj.stringValue,
              !raw.isEmpty else {
            return
        }
        delivered = true
        session.stopRunning()
        onCodeScanned?(raw)
    }
}
