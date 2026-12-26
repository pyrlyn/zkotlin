package ci

import (
	"github.com/pyrlyn/ci/pipeline"
	shared "github.com/pyrlyn/ci/steps"
)

// ZKotlin compiler: macOS (Apple Silicon) build, compiler/test.sh, upstream tests (also under --leak-check, gated
// against a baseline); Linux x86_64 build and golden tests; Linux arm64 with a cross-built compiler
// (compiler/test.sh); the JVM build in mutation/jvm.
// The CLR matrix runs real dotnet on Linux x86_64, Linux arm64 and macOS arm64. macOS x86_64 executes
// those assemblies with the x64 runtime under Rosetta. Windows x86_64 executes the Linux x86_64 assemblies.
// Linux x86_64 also runs compiler/tests/dotnet/bench.py (phases, cold/warm, RSS, sizes).
//
// Order: the Linux jobs, then macOS and Windows. A failed job stops the rest. A pull request starts this
// workflow once, when it is opened or marked ready for review; drafts and later pushes start nothing. Comment
// `/ci` or `run ci` on the pull request to run it for the last commit (ci-command.yml). GitHub does not count
// such a run on the pull request, so `manual-result` copies its result to the commit.
workflows: compiler: {
	name: "compiler"
	on: {
		// Re-request this workflow on a branch when a hosted macOS job is dropped for capacity
		// (gh workflow run compiler.yml --ref <branch>). ci-command.yml starts it too.
		workflow_dispatch: null
		pull_request: {
			types: pipeline.#PullRequestTypes
			paths: ["compiler/**", "native/gc/**", "bench/gc", "bench/wasm/**", "bin/zkotlinc", "bin/newkotlinc", "mutation/**", ".github/workflows/compiler.yml"]
		}
		push: {
			branches: ["main"]
			paths:    ["compiler/**", "native/gc/**", "bench/gc", "bench/wasm/**", "bin/zkotlinc", "bin/newkotlinc", "mutation/**", ".github/workflows/compiler.yml"]
		}
	}
	// A pull request and the manual runs on its branch share a group, so a new run replaces the old one.
	concurrency: pipeline.#Concurrency & {#prefix: "compiler", #push: "ref"}
	jobs: {
		workflows: pipeline.#Generated & {#stopRun: true}
		test: {
			needs: ["linux", "linux-arm64-compiler", "linux-arm64", "mutation-jvm"]
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "macos-26"
			"timeout-minutes": 120
			env: KN_VERSION: "2.4.21"
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				// Native Zig GC port / gc-libs need 0.17.1. Legacy native/gc/c/tests/zig was written for 0.16.x.
				// Collectors come from the pinned pyrlyn/zgc package (native/gc/build.zig.zon);
				// ensure_pkg.sh materializes it and the native/gc/zig symlink (not in git).
				uses: shared.#Actions.setupZig.ref
				with: version: "0.17.1"
			}, {
				// Pre-existing gap vs 6704d2b: runners do not ship mimalloc; default --alloc mimalloc needs it.
				name: "mimalloc (default allocator)"
				run:  "brew install mimalloc"
			}, {
				// macos-15 images ship Homebrew llvm@18 while /usr/bin/clang is LLVM 17; findOpt picks newest llvm@N
				// and then rejects it. Pair NK_CC/NK_OPT to the same Homebrew llvm so IR major matches.
				name: "Pin matching Homebrew LLVM opt/clang"
				run: """
					llvm_prefix="$(ls -d /opt/homebrew/opt/llvm@* /opt/homebrew/opt/llvm 2>/dev/null | sort -V | tail -1)"
					test -n "$llvm_prefix" && test -x "$llvm_prefix/bin/opt" && test -x "$llvm_prefix/bin/clang"
					echo "NK_OPT=$llvm_prefix/bin/opt" >> "$GITHUB_ENV"
					echo "NK_CC=$llvm_prefix/bin/clang" >> "$GITHUB_ENV"
					"$llvm_prefix/bin/opt" --version | head -1
					"$llvm_prefix/bin/clang" --version | head -1

					"""
			}, {
				name: "Kotlin/Native toolchain"
				run: """
					mkdir -p ~/.konan
					curl -fsSL "https://github.com/JetBrains/kotlin/releases/download/v${KN_VERSION}/kotlin-native-prebuilt-macos-aarch64-${KN_VERSION}.tar.gz" | tar xz -C ~/.konan

					"""
			}, {
				name: "Build Zig GC static libs"
				run: """
					zig version
					bash native/gc/ensure_pkg.sh
					( cd native/gc/zig && zig build gc-libs )

					"""
			}, {
				name: "Build compiler"
				run:  "ZKOTLIN_KN_FLAGS=-opt compiler/build.sh"
			}, {
				name: "compiler/test.sh"
				env: KN_STRICT: "1"
				run: "compiler/test.sh"
			}, {
				// --target=wasm: golden tests under node's WASI, the module size budget and the relative performance checks
				// (compiler/tests/wasm).
				name: "Wasm golden, size and performance tests"
				run:  "compiler/tests/wasm/run.sh && compiler/tests/wasm/size.sh && compiler/tests/wasm/perf.sh"
			}, {
				// runtime.c's number formatting (kxfmt.h) against libc's snprintf/strtod.
				name: "Runtime unit tests"
				run:  "compiler/tests/runtime/run.sh"
			}, {
				name: "Upstream tests"
				run:  "python3 compiler/tests/upstream/run.py --nkc compiler/build/zkotlinc.kexe --jobs 3"
			}, {
				// Known leaks are listed in leak-baseline-macos.txt: a new LEAK (or any other new non-PASS) fails the job,
				// a fixed one is reported so the baseline can shrink. The generated range file arrayIndices.kt
				// compiles in about 5s; under --jobs 3 that has crossed the 10s default once, so the cap is 20s.
				name: "Upstream tests under --leak-check (against the baseline)"
				run:  "python3 compiler/tests/upstream/run.py --leak-check --nkc compiler/build/zkotlinc.kexe --jobs 3 --timeout 20 --baseline compiler/tests/upstream/leak-baseline-macos.txt"
			}, {
				uses: shared.#Actions.setupDotnet.ref
				with: {
					// SDK 11 builds the tools. Offline net10.0 restore and execution need the 10.x packs and runtime.
					"dotnet-version": """
						10.0.x
						11.0.x

						"""
				}
			}, {
				name: "Verify SDK selection and offline CLR restore"
				run: """
					dotnet --version | grep -E '^11\\.0\\.'
					dotnet --list-runtimes | grep -E '^Microsoft\\.NETCore\\.App 10\\.0\\.'
					dotnet restore compiler/runtime/dotnet/CilAssembler.csproj --configfile compiler/runtime/dotnet/NuGet.Config

					"""
			}, {
				name: ".NET compatibility matrix"
				run:  "python3 compiler/tests/dotnet/matrix.py --publish compiler/build/dotnet-matrix"
			}, {
				name: ".NET compatibility matrix on macOS x64"
				run:  "bash compiler/tests/dotnet/osx-x64.sh compiler/build/dotnet-matrix"
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}
		// Binding-generator --kn output, compiled and run with stock Kotlin/Native 2.4.21. A missing
		// toolchain fails (KN_STRICT). This job is meant to be a required check of its own; the
		// repository ruleset is not writable from this PR, so it must be added there separately.
		kn: {
			name:  "kn.sh (Kotlin/Native 2.4.21)"
			needs: ["linux", "linux-arm64-compiler", "linux-arm64", "mutation-jvm"]
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "macos-26"
			"timeout-minutes": 60
			env: {
				KN_VERSION: "2.4.21"
				KN_STRICT:  "1"
			}
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupZig.ref
				with: version: "0.17.1"
			}, {
				name: "mimalloc (default allocator)"
				run:  "brew install mimalloc"
			}, {
				name: "Pin matching Homebrew LLVM opt/clang"
				run: """
					llvm_prefix="$(ls -d /opt/homebrew/opt/llvm@* /opt/homebrew/opt/llvm 2>/dev/null | sort -V | tail -1)"
					test -n "$llvm_prefix" && test -x "$llvm_prefix/bin/opt" && test -x "$llvm_prefix/bin/clang"
					echo "NK_OPT=$llvm_prefix/bin/opt" >> "$GITHUB_ENV"
					echo "NK_CC=$llvm_prefix/bin/clang" >> "$GITHUB_ENV"

					"""
			}, {
				name: "Kotlin/Native toolchain"
				run: """
					mkdir -p ~/.konan
					curl -fsSL "https://github.com/JetBrains/kotlin/releases/download/v${KN_VERSION}/kotlin-native-prebuilt-macos-aarch64-${KN_VERSION}.tar.gz" | tar xz -C ~/.konan

					"""
			}, {
				name: "Build Zig GC static libs"
				run: """
					bash native/gc/ensure_pkg.sh
					( cd native/gc/zig && zig build gc-libs )

					"""
			}, {
				name: "Build compiler"
				run:  "ZKOTLIN_KN_FLAGS=-opt compiler/build.sh"
			}, {
				name: "compiler/tests/ffi/kn.sh"
				run:  "compiler/tests/ffi/kn.sh"
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}
		linux: {
			if: pipeline.#NotDraft
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 90
			env: KN_VERSION: "2.4.21"
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupZig.ref
				with: version: "0.17.1"
			}, {
				// The JVM target's runtime (KxRt.java) uses Math.unsignedMultiplyHigh (Java 18+); the image default is 17.
				uses: shared.#Actions.setupJava.ref
				with: {
					distribution:   "temurin"
					"java-version": "21"
				}
			}, {
				uses: shared.#Actions.setupDotnet.ref
				with: {
					// SDK 11 builds the tools. Offline net10.0 restore and execution need the 10.x packs and runtime.
					"dotnet-version": """
						10.0.x
						11.0.x

						"""
				}
			}, {
				name: "Verify SDK selection and offline CLR restore"
				run: """
					dotnet --version | grep -E '^11\\.0\\.'
					dotnet --list-runtimes | grep -E '^Microsoft\\.NETCore\\.App 10\\.0\\.'
					dotnet restore compiler/runtime/dotnet/CilAssembler.csproj --configfile compiler/runtime/dotnet/NuGet.Config

					"""
			}, {
				// ubuntu-26.04 images ship clang/opt 20–22. Picking the newest opt (LLVM 22)
				// leaves it ahead of clang / toolchain/cc (LLVM 21), which cannot read newer IR.
				// Pair NK_OPT to the same LLVM major as NK_CC, as the macOS job already does.
				name: "clang, opt, mimalloc and sqlite (ffi test)"
				run: """
					sudo apt-get update
					sudo apt-get install -y clang llvm libmimalloc-dev libsqlite3-dev
					NK_CC=$(command -v clang)
					cc_major=$("$NK_CC" --version | sed -n 's/.*clang version \\([0-9][0-9]*\\).*/\\1/p' | head -1)
					test -n "$cc_major"
					if ! [ -x "/usr/lib/llvm-${cc_major}/bin/opt" ]; then
					  sudo apt-get install -y "llvm-${cc_major}"
					fi
					NK_OPT="/usr/lib/llvm-${cc_major}/bin/opt"
					test -x "$NK_CC" && test -x "$NK_OPT"
					echo "NK_CC=$NK_CC" >> "$GITHUB_ENV"
					echo "NK_OPT=$NK_OPT" >> "$GITHUB_ENV"
					"$NK_CC" --version | head -1
					"$NK_OPT" --version | head -1

					"""
			}, {
				name: "Kotlin/Native toolchain"
				run: """
					mkdir -p ~/.konan
					curl -fsSL "https://github.com/JetBrains/kotlin/releases/download/v${KN_VERSION}/kotlin-native-prebuilt-linux-x86_64-${KN_VERSION}.tar.gz" | tar xz -C ~/.konan

					"""
			}, {
				name: "Build Zig GC static libs"
				run: """
					bash native/gc/ensure_pkg.sh
					( cd native/gc/zig && zig build gc-libs )

					"""
			}, {
				name: "Build compiler"
				run:  "ZKOTLIN_KN_FLAGS=-opt compiler/build.sh"
			}, {
				name: "compiler/test.sh"
				env: KN_STRICT: "1"
				run: "compiler/test.sh"
			}, {
				// The .NET target must produce and execute a genuine PE/CLI assembly; no skipped green check.
				name: ".NET scalar CIL golden and rejection"
				run:  "compiler/tests/dotnet/run.sh"
			}, {
				name: ".NET compatibility matrix"
				run:  "python3 compiler/tests/dotnet/matrix.py --publish compiler/build/dotnet-matrix"
			}, {
				uses: shared.#Actions.uploadArtifact.ref
				with: {
					name:                "zkotlin-dotnet-matrix"
					path:                "compiler/build/dotnet-matrix"
					"if-no-files-found": "error"
					"retention-days":    3
				}
			}, {
				name: ".NET speed, size and memory measurements"
				run: """
					if ! command -v node >/dev/null; then
					  sudo apt-get update
					  sudo apt-get install -y nodejs || echo "nodejs package unavailable"
					fi
					if ! [ -x /usr/lib/llvm-22/bin/opt ]; then
					  sudo apt-get update
					  sudo apt-get install -y llvm-22 || echo "llvm-22 package unavailable"
					fi
					python3 compiler/tests/dotnet/bench.py --rounds 2 --out compiler/build/clr13-report.json

					"""
			}, {
				name: "Upstream tests"
				run:  "python3 compiler/tests/upstream/run.py --nkc compiler/build/zkotlinc.kexe --jobs 4"
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}

		// Linux arm64. Kotlin/Native runs on macOS and on Linux x86_64 only, so the compiler for this platform is
		// cross-built here and handed to the job below, which runs it on a real arm64 runner.
		"linux-arm64-compiler": {
			if: pipeline.#NotDraft
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 20
			env: KN_VERSION: "2.4.21"
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				name: "Kotlin/Native toolchain"
				run: """
					mkdir -p ~/.konan
					curl -fsSL "https://github.com/JetBrains/kotlin/releases/download/v${KN_VERSION}/kotlin-native-prebuilt-linux-x86_64-${KN_VERSION}.tar.gz" | tar xz -C ~/.konan

					"""
			}, {
				name: "Cross-build the compiler for linux_arm64"
				run: """
					ZKOTLIN_KN_TARGET=linux_arm64 ZKOTLIN_KN_FLAGS=-opt compiler/build.sh
					file compiler/build/linux_arm64/zkotlinc.kexe

					"""
			}, {
				uses: shared.#Actions.uploadArtifact.ref
				with: {
					name:                "zkotlinc-linux-arm64"
					path:                "compiler/build/linux_arm64/zkotlinc.kexe"
					"if-no-files-found": "error"
					"retention-days":    3
				}
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}
		"linux-arm64": {
			needs: ["workflows", "linux-arm64-compiler"]
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "ubuntu-26.04-arm"
			"timeout-minutes": 90
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupZig.ref
				with: version: "0.17.1"
			}, {
				// As in the x86_64 job: the JVM target's runtime needs Java 18+.
				uses: shared.#Actions.setupJava.ref
				with: {
					distribution:   "temurin"
					"java-version": "21"
				}
			}, {
				// As in the x86_64 job: opt of the same LLVM major as clang.
				name: "clang, opt, mimalloc and sqlite"
				run: """
					sudo apt-get update
					sudo apt-get install -y clang llvm libmimalloc-dev libsqlite3-dev
					NK_CC=$(command -v clang)
					cc_major=$("$NK_CC" --version | sed -n 's/.*clang version \\([0-9][0-9]*\\).*/\\1/p' | head -1)
					test -n "$cc_major"
					if ! [ -x "/usr/lib/llvm-${cc_major}/bin/opt" ]; then
					  sudo apt-get install -y "llvm-${cc_major}"
					fi
					NK_OPT="/usr/lib/llvm-${cc_major}/bin/opt"
					test -x "$NK_CC" && test -x "$NK_OPT"
					echo "NK_CC=$NK_CC" >> "$GITHUB_ENV"
					echo "NK_OPT=$NK_OPT" >> "$GITHUB_ENV"
					uname -m
					"$NK_CC" --version | head -1
					"$NK_OPT" --version | head -1

					"""
			}, {
				uses: shared.#Actions.downloadArtifact.ref
				with: {
					name: "zkotlinc-linux-arm64"
					path: "compiler/build"
				}
			}, {
				name: "The compiler runs here"
				run: """
					chmod +x compiler/build/zkotlinc.kexe
					file compiler/build/zkotlinc.kexe
					ldd compiler/build/zkotlinc.kexe

					"""
			}, {
				name: "Build Zig GC static libs"
				run: """
					bash native/gc/ensure_pkg.sh
					( cd native/gc/zig && zig build gc-libs )

					"""
			}, {

				// Everything compiler/test.sh runs, the ARC suite included. Kotlin/Native has no host distribution here, so
				// its comparison check reports SKIP; the macOS and x86_64 jobs run it.
				name: "compiler/test.sh"
				run:  "compiler/test.sh"
			}, {
				uses: shared.#Actions.setupDotnet.ref
				with: {
					// SDK 11 builds the tools. Offline net10.0 restore and execution need the 10.x packs and runtime.
					"dotnet-version": """
						10.0.x
						11.0.x

						"""
				}
			}, {
				name: "Verify SDK selection and offline CLR restore"
				run: """
					dotnet --version | grep -E '^11\\.0\\.'
					dotnet --list-runtimes | grep -E '^Microsoft\\.NETCore\\.App 10\\.0\\.'
					dotnet restore compiler/runtime/dotnet/CilAssembler.csproj --configfile compiler/runtime/dotnet/NuGet.Config

					"""
			}, {
				// The cross-built compiler runs here, and dotnet executes the assemblies it produces.
				name: ".NET compatibility matrix"
				run:  "python3 compiler/tests/dotnet/matrix.py"
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}
		"mutation-jvm": {
			if: pipeline.#NotDraft
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 30
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupJava.ref
				with: {
					distribution:   "temurin"
					"java-version": "21"
				}
			}, {
				uses: shared.#Actions.setupDotnet.ref
				with: {
					// SDK 11 builds the tools. Offline net10.0 restore and execution need the 10.x packs and runtime.
					"dotnet-version": """
						10.0.x
						11.0.x

						"""
				}
			}, {
				name: "Verify SDK selection and offline CLR restore"
				run: """
					dotnet --version | grep -E '^11\\.0\\.'
					dotnet --list-runtimes | grep -E '^Microsoft\\.NETCore\\.App 10\\.0\\.'
					dotnet restore compiler/runtime/dotnet/CilAssembler.csproj --configfile compiler/runtime/dotnet/NuGet.Config

					"""
			}, {
				uses: shared.#Actions.setupGradle.ref
			}, {
				// The JVM build compiles compiler/src (minus driver/); run raw IR and actual CLR tests, too.
				name:                "Build, order independence and raw CLR IR tests"
				"working-directory": "mutation/jvm"
				run:                 "gradle --no-daemon test --tests 'zkotlin.mutation.GoldenTest.compilationOrderDoesNotAffectIr' --tests 'zkotlin.mutation.LlvmIrGlobalsTest' --tests 'zkotlin.mutation.CilCfgTest'"
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}

		// Executes the assemblies built on Linux x86_64. This job does not build the compiler:
		// Kotlin/Native has no Windows host in this workflow, and a missing runtime is not a skip.
		"dotnet-windows": {
			name:  "dotnet windows-x64"
			needs: ["linux", "linux-arm64-compiler", "linux-arm64", "mutation-jvm"]
			permissions: {
				contents: "read"
				actions:  "write" // stop the run when this job fails
			}
			"runs-on":         "windows-2025"
			"timeout-minutes": 30
			defaults: run: shell: "bash"
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupPython.ref
				with: "python-version": "3.15"
			}, {
				uses: shared.#Actions.setupDotnet.ref
				with: "dotnet-version": """
					10.0.x
					11.0.x

					"""
			}, {
				name: "Verify SDK selection and offline CLR restore"
				run: """
					dotnet --version | grep -E '^11\\.0\\.'
					dotnet --list-runtimes | grep -E '^Microsoft\\.NETCore\\.App 10\\.0\\.'
					dotnet restore compiler/runtime/dotnet/CilAssembler.csproj --configfile compiler/runtime/dotnet/NuGet.Config

					"""
			}, {
				uses: shared.#Actions.downloadArtifact.ref
				with: {
					name: "zkotlin-dotnet-matrix"
					path: "compiler/build/dotnet-matrix"
				}
			}, {
				name: ".NET compatibility matrix"
				run:  "python3 compiler/tests/dotnet/matrix.py --execute compiler/build/dotnet-matrix"
			}, {
				if:   "failure()"
				uses: pipeline.#Uses.stopRun
			}]
		}
		"manual-result": pipeline.#ManualResult & {needs: ["workflows", "test", "kn", "linux", "linux-arm64-compiler", "linux-arm64", "mutation-jvm", "dotnet-windows"]}
	}
}
