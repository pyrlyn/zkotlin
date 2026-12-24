---
title: .NET target support policy
tags:
  - zkotlin
  - reference
---

# .NET target support policy

What `--target dotnet` promises, what a published program needs, and how to go back.
[Experimental .NET target](dotnet.md) describes how it works. The target is **experimental**:
a release may change the ABI between a program and its private runtime, and a program is
recompiled, not relinked, for a new compiler.

## Supported subset

- [`matrix.txt`](../tests/dotnet/matrix.txt) is the list of record. `PASS` cases compile, run and
  print the expected output on every host below. `UNSUPPORTED` cases are rejected.
- The compiler rejects a reachable construct it cannot translate. It then publishes no file.
- Not supported: custom exception classes, `external fun` other than the approved `System.Math.Abs`
  pair, PInvoke, argument-taking `main`, compare-exchange and other atomic read-modify-write
  operations, `@Serializable` encoding, member overloads that share a name across an override,
  `--minify`, and collector or link options.

## Versions and hosts

| Part | Requirement |
| --- | --- |
| Build | A .NET SDK whose major version is 10 or later on `PATH`. CI uses SDK 10. |
| Run | `Microsoft.NETCore.App` 10.0.0 or a later 10.x. The host's default roll-forward does not accept another major version. |
| Compile and run | Linux x86_64, Linux arm64, macOS arm64 |
| Run only | macOS x86_64 (tested under Rosetta), Windows x86_64 |

Support for .NET 10 ends no later than Microsoft's own support for it. Another major version
is a change of target framework: it needs its own pull request and a full matrix run.

## Files to ship

| File | Needed to run |
| --- | --- |
| `app.dll` | yes |
| `app.runtimeconfig.json` | yes |
| `ZKotlin.Runtime.<hash>.dll` | yes, when the compiler published one |
| `app.deps.json` | no; it lists the same files for tools |
| `app.pdb` | no; it adds Kotlin file names and lines to stack traces |

The output is framework-dependent and IL only. There is no installer, NuGet package, native
launcher, self-contained build, trimming or NativeAOT, and the assemblies are not signed or
strong-named. Start the program with `dotnet app.dll`.

Programs in one directory share the runtime file when its name is the same. Keep it until
the last program that names it in `deps.json` is gone.

## Runtime dependencies and licenses

- A program references only `Microsoft.NETCore.App` assemblies and its private runtime. There are no
  NuGet packages: the build clears every package source. The network is not used at run time by
  the runtime library.
- The private runtime is compiled from [`runtime/dotnet/memory`](../runtime/dotnet/memory), which is
  this repository's code under its [license](../../LICENSE). Shipping a program ships that file.
- The .NET runtime and SDK are not redistributed. They are MIT-licensed, with their own
  `LICENSE.txt` and `ThirdPartyNotices.txt` in the installation. A distributor who bundles the
  runtime must carry those notices.

## Deterministic output

The same compiler, SDK version, source bytes, source path as given on the command line and
output file name produce byte-identical files in any directory. This covers the program, PDB,
`deps.json`, `runtimeconfig.json` and the private runtime.

- The runtime's name is a hash of its sources and the SDK version. Another SDK gives another
  name, so both files can exist side by side.
- If a file with that name already exists, its contents must match. The compiler does not
  replace it and stops when they differ.
- No published file contains the private build directory or the commit of a surrounding Git
  repository. The PDB does contain the source path.
- Equal output across different SDK versions or operating systems is not promised.

## Diagnostics

| Message | Cause |
| --- | --- |
| `.NET SDK 10 is required on PATH` | There is no `dotnet`. |
| `.NET SDK 10 is required: ... found no SDK` | Only a runtime is installed, or `global.json` selects a missing SDK. |
| `.NET SDK 10 is required, but ... is <version>` | The selected SDK is too old. |
| `paths must be unused` | An output file exists. The compiler never overwrites one. |
| `exists with other contents` | A different file has the private runtime's name. Use another directory. |
| `dotnet: ...` | The program uses a construct outside the supported subset. |

The compiler turns off the SDK's first-use HTTPS development certificate and its telemetry for
the commands it starts. A value already set in the environment wins.

## Known limits

- Reference cycles between objects or through collections are not collected.
- Strings are UTF-8 with byte lengths and indices, as in the native target.
- Coroutines are single-threaded with a virtual clock.
- An uncaught exception has the closest .NET type, not the Kotlin name. In a program that
  contains `try`, its stack trace does not name the original line.
- Publication is not atomic across a crash. A failure after the first file can leave sidecars.
- Speed and memory use are measured, not promised: see [Measurements](dotnet.md#measurements).

## Rollback

The target changes nothing outside its output files. There is no state to migrate.

- **A program:** keep the previous set of files and restore the whole set. Do not mix a program
  with a runtime from another build. A renamed runtime does not load.
- **The compiler:** check out the previous revision and compile into an empty directory.
- **The target:** build with `--target native` or `--target jvm`. Sources that do not call the
  approved .NET functions need no change.

## Release check

A change to the target needs [`run.sh`](../tests/dotnet/run.sh), the matrix on every host above and
the native, JVM, JS and Wasm regressions. All of them run in the
[compiler workflow](../../.github/workflows/compiler.yml). A new `UNSUPPORTED`, `MISCOMPILE` or
`CRASH` verdict for a case that passed blocks the release.
