#!/usr/bin/env bash
# Keep NuGet and MSBuild files outside the Windows checkout on shared drives.
set -euo pipefail
cd "$(dirname "$0")/.."
tools="${TOMEKI_TOOLS:-$HOME/.local/share/tomeki-linux}"
if [[ -x "$tools/dotnet/dotnet" ]]; then
    export DOTNET_ROOT="$tools/dotnet" PATH="$tools/dotnet:$PATH"
fi
export NUGET_PACKAGES="${NUGET_PACKAGES:-$tools/nuget}"
export DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1 DOTNET_PROCESSOR_COUNT=2
out="${TOMEKI_DESKTOP_OUTPUT:-$tools/desktop-artifacts}"
opts=(--artifacts-path "$out" -c Release -m:2)
build_linux() {
    dotnet publish desktop-linux "${opts[@]}" -r linux-x64 --self-contained true -o "$out/linux"
}
build_windows() {
    dotnet publish desktop/Tomeki.csproj "${opts[@]}" -p:EnableWindowsTargeting=true \
        -p:RestorePackagesPath="$NUGET_PACKAGES" -o "$out/windows"
}
check_desktop() {
    dotnet build desktop-tests "${opts[@]}"
    dotnet "$out/bin/Tomeki.Checks/release/Tomeki.Checks.dll"
    build_linux
    if command -v xvfb-run >/dev/null; then
        xvfb-run -a "$out/linux/Tomeki.Linux" --smoke "$out/ui"
    else
        "$out/linux/Tomeki.Linux" --smoke "$out/ui"
    fi
}
case "${1:---check}" in
    --linux) build_linux ;;
    --windows) build_windows ;;
    --check) check_desktop ;;
    --all) check_desktop; build_windows ;;
    *) echo "Use --check, --linux, --windows or --all" >&2; exit 2 ;;
esac
