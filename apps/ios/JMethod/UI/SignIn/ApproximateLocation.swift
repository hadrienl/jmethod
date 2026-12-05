import CoreLocation

/// « Autour de moi » : une seule lecture de la position approximative, demandée à l'usage. Aucune position n'est
/// gardée ni journalisée ; seule la position arrondie au centième part vers l'annuaire (`SchoolDirectory`).
@MainActor
protocol ApproximateLocating: AnyObject {
    /// nil si l'accès est refusé, restreint ou si la position n'arrive pas dans le délai.
    func currentPosition() async -> (latitude: Double, longitude: Double)?
}

@MainActor
final class ApproximateLocation: NSObject, ApproximateLocating, CLLocationManagerDelegate {
    static let refusedMessage = "Sans accès à ta position, cherche ta ville."
    private static let timeout: Duration = .seconds(15)

    private let manager = CLLocationManager()
    private var authorization: CheckedContinuation<Void, Never>?
    private var reading: CheckedContinuation<CLLocation?, Never>?
    private var timer: Task<Void, Never>?

    override init() {
        super.init()
        manager.delegate = self
        // Précision réduite (environ quelques kilomètres) : suffisante pour un rayon de 20 km.
        manager.desiredAccuracy = kCLLocationAccuracyReduced
    }

    func currentPosition() async -> (latitude: Double, longitude: Double)? {
        guard reading == nil, authorization == nil else { return nil }
        if manager.authorizationStatus == .notDetermined {
            await withCheckedContinuation { authorization = $0; manager.requestWhenInUseAuthorization() }
        }
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways: break
        default: return nil
        }
        let location = await withCheckedContinuation { (continuation: CheckedContinuation<CLLocation?, Never>) in
            reading = continuation
            manager.requestLocation()
            timer = Task { [weak self] in
                try? await Task.sleep(for: Self.timeout)
                guard !Task.isCancelled else { return }
                self?.finishReading(nil)
            }
        }
        return location.map { ($0.coordinate.latitude, $0.coordinate.longitude) }
    }

    private func finishReading(_ location: CLLocation?) {
        timer?.cancel()
        timer = nil
        manager.stopUpdatingLocation()
        let continuation = reading
        reading = nil
        continuation?.resume(returning: location)
    }

    // Le gestionnaire est créé sur le fil principal : ses rappels y arrivent aussi.
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        MainActor.assumeIsolated {
            guard manager.authorizationStatus != .notDetermined, let continuation = authorization else { return }
            authorization = nil
            continuation.resume()
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        let last = locations.last
        MainActor.assumeIsolated { finishReading(last) }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        MainActor.assumeIsolated { finishReading(nil) }
    }
}
