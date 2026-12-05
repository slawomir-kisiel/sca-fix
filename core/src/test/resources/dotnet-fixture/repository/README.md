# .NET test repository fixture

This fixture is intentionally self-contained and does not require an SDK or network
access. It covers the configuration forms needed by the .NET pipeline:

- `src/App/App.csproj` has a direct versioned `PackageReference`, a `ProjectReference`
  and two target frameworks;
- `src/Worker/Worker.csproj` uses a versionless `PackageReference` managed by
  `Directory.Packages.props` and an MSBuild property for another package version;
- `tests/App.Tests/App.Tests.csproj` is a test project;
- `packages.lock.json` and `project.assets.json` are static local-analysis inputs.

All paths are relative to this fixture root and must be loaded through the classpath.
