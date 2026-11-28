## Summary

What changed and why?

Closes #

---

## Type of Change

- [ ] Bug fix
- [ ] New feature
- [ ] Breaking change
- [ ] Performance improvement
- [ ] UI / UX update
- [ ] Documentation
- [ ] Build / CI
- [ ] Refactor

---

## Testing

Check what you ran:

- [ ] Android debug build (`./gradlew :composeApp:installDebug`)
- [ ] Android release build & lint (`./gradlew :composeApp:lintRelease :composeApp:assembleRelease`)
- [ ] Android / shared unit tests (`./gradlew :composeApp:testDebugUnitTest`)
- [ ] Windows WinUI 3 build (`dotnet build desktop-winui/VoidPlayer.WinUI.csproj -c Release -p:Platform=x64`)
- [ ] Windows unit tests (`dotnet test desktop-winui.Tests/VoidPlayer.WinUI.Tests.csproj -c Release`)
- [ ] Tested on a device or emulator (model / OS):

---

## Screenshots

Before and after screenshots if the UI changed:

| Before | After |
|:---:|:---:|
| | |

---

## Checklist

- [ ] Platform code stays isolated (`commonMain` / `androidMain` / `desktop-winui`).
- [ ] No new compiler warnings or lint errors.
- [ ] No proprietary libraries, ads, or telemetry added (F-Droid compliant).
- [ ] Updated `CHANGELOG.md` or `ROADMAP.md` if needed.
- [ ] Targets the `v2` branch.
