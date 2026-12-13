#!/bin/sh
set -eu
tests="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
source="$tests/../iosApp/Screens/TrainMap"
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
swiftc "$source/TrainTrackProfile.swift" "$source/ProfileGPSAxis.swift" \
    "$source/ProfileReferenceMarkerGeometry.swift" \
    "$source/TrainProfileSpeedPreview.swift" "$source/ProfileCompositeWarningProjection.swift" \
    "$source/CompositeDU61Voice.swift" "$tests/CompositeProfileChecks.swift" -o "$temp/composite-profile-checks"
"$temp/composite-profile-checks"
