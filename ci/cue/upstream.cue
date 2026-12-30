package ci

import "list"
import shared "github.com/pyrlyn/ci/steps"

_checkoutSync: {
	uses: shared.#Actions.checkout.ref
	with: "persist-credentials": false
}

// Use the compiler workflow's tool versions, including its matched LLVM pair.
_linuxSteps: workflows.compiler.jobs.linux.steps
_syncKonan: {
	name: "Kotlin/Native toolchain"
	run: """
		mkdir -p ~/.konan
		curl --proto '=https' --proto-redir '=https' --tlsv1.2 -fsSL --retry 3 "https://github.com/JetBrains/kotlin/releases/download/v${KN_VERSION}/kotlin-native-prebuilt-linux-x86_64-${KN_VERSION}.tar.gz" | tar xz -C ~/.konan
		"""
}
_syncTools: [_checkoutSync, _linuxSteps[1], _linuxSteps[2], _linuxSteps[3], _linuxSteps[5], {
	uses: shared.#Actions.downloadArtifact.ref
	with: {name: "compiler", path: "compiler/build"}
}]

workflows: upstream: {
	name: "upstream"
	on: {
		schedule:          [{cron: "17 4 * * *"}]
		workflow_dispatch: null
	}
	concurrency: {group: "upstream", "cancel-in-progress": false}
	permissions: contents: "read"
	jobs: {
		check: {
			permissions: {
				contents:        "read"
				"pull-requests": "read"
			}
			if:        "github.ref == 'refs/heads/main' && github.repository == 'pyrlyn/zkotlin'"
			"runs-on": "ubuntu-26.04"
			outputs: {
				commit:   "${{ steps.inventory.outputs.commit }}"
				previous: "${{ steps.inventory.outputs.previous }}"
			}
			steps: [_checkoutSync, {run: "python3 compiler/tests/upstream/test_sync.py"}, {
				id: "inventory"
				env: GH_TOKEN: "${{ github.token }}"
				run: "python3 compiler/tests/upstream/sync.py check"
			}]
		}
		build: {
			needs:     ["check"]
			if:        "needs.check.outputs.commit != ''"
			"runs-on": "ubuntu-26.04"
			env: KN_VERSION: "2.4.21"
			steps: [_checkoutSync, _linuxSteps[2], _syncKonan, _linuxSteps[8], {
				uses: shared.#Actions.uploadArtifact.ref
				with: {
					name:                "compiler"
					path:                "compiler/build/zkotlinc.kexe"
					"if-no-files-found": "error"
				}
			}]
		}
		classify: {
			needs:             ["check", "build"]
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 360
			strategy: {
				"fail-fast":    false
				"max-parallel": 3
				matrix: {
					mode:     ["epoch", "perceus", "incremental", "compact", "rc", "arc", "jvm", "js", "wasm", "dotnet"]
					revision: ["before", "after"]
				}
			}
			env: {
				MODE:     "${{ matrix.mode }}"
				REVISION: "${{ matrix.revision }}"
				UPSTREAM: "${{ matrix.revision == 'before' && needs.check.outputs.previous || needs.check.outputs.commit }}"
			}
			steps: list.Concat([_syncTools, [{
				if:   "matrix.mode == 'js'"
				uses: shared.#Actions.mise.ref
				with: {
					version: "2026.12.15"
					cache:   false
				}
			}, {
				run: """
					chmod +x compiler/build/zkotlinc.kexe
					zig version
					java -version
					node --version
					dotnet --version
					dotnet --list-runtimes
					python3 --version
					native/gc/ensure_pkg.sh
					flags=()
					case "$MODE" in
					  arc) (cd compiler/runtime/arc && zig build); flags+=(--leak-check) ;;
					  js|wasm) bin/zkotlinc --gc-libs-only --target="$MODE" ;;
					  jvm|dotnet) ;;
					  *) (cd native/gc/zig && zig build gc-libs); flags+=(--leak-check) ;;
					esac
					python3 compiler/tests/upstream/import.py --update "$UPSTREAM" --mode "$MODE" \\
					  --jobs 4 --timeout 120 --results "results/$REVISION" "${flags[@]}"
					"""
			}, {
				if:   "always()"
				uses: shared.#Actions.uploadArtifact.ref
				with: {
					name:                "matrix-${{ matrix.revision }}-${{ matrix.mode }}"
					path:                "results/"
					"if-no-files-found": "error"
				}
			}]])
		}
		regression: {
			needs:             ["build"]
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 180
			env: KN_VERSION: "2.4.21"
			steps: list.Concat([_syncTools, [_syncKonan, {
				run: "chmod +x compiler/build/zkotlinc.kexe"
			}, _linuxSteps[9], _linuxSteps[10], _linuxSteps[11], {
				run: "compiler/tests/runtime/run.sh"
			}, {
				run: "compiler/tests/ffi/compare.sh"
			}, {
				run: "JOBS=4 compiler/tests/wasm/run.sh"
			}, {
				run: "compiler/tests/wasm/size.sh"
			}, {
				run: "compiler/tests/wasm/perf.sh"
			}]])
		}
		publish: {
			needs:     ["check", "classify", "regression"]
			if:        "always() && !cancelled() && needs.classify.result == 'success'"
			"runs-on": "ubuntu-26.04"
			permissions: {
				contents:        "write"
				"pull-requests": "write"
			}
			steps: [_checkoutSync & {with: "fetch-depth": 0}, {
				uses: shared.#Actions.downloadArtifact.ref
				with: {
					pattern:          "matrix-*"
					path:             "${{ runner.temp }}/verdicts"
					"merge-multiple": true
				}
			}, {
				env: UPSTREAM: "${{ needs.check.outputs.commit }}"
				run: """
					python3 -I compiler/tests/upstream/import.py --update "$UPSTREAM" \\
					  --from-results "$RUNNER_TEMP/verdicts" --summary summary.md
					cat summary.md >> "$GITHUB_STEP_SUMMARY"
					"""
			}, {
				env: {
					GH_TOKEN:   "${{ github.token }}"
					REGRESSION: "${{ needs.regression.result }}"
				}
				run: "python3 compiler/tests/upstream/sync.py push"
			}]
		}
	}
}
