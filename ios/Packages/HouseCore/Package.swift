// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "HouseCore",
    platforms: [
        .iOS(.v17),
        .watchOS(.v10),
        .macOS(.v14),
    ],
    products: [
        .library(
            name: "HouseCore",
            targets: ["HouseCore"]
        ),
    ],
    targets: [
        .target(
            name: "HouseCore",
            path: "Sources/HouseCore",
            resources: [
                .process("Resources"),
            ]
        ),
        .testTarget(
            name: "HouseCoreTests",
            dependencies: ["HouseCore"],
            path: "Tests/HouseCoreTests"
        ),
    ]
)
