package ci

import (
	"github.com/pyrlyn/ci/pipeline"
	shared "github.com/pyrlyn/ci/steps"
)

// zpit: unit tests and a pinned-fixture mutation-score gate (see zpit/ci.sh).
// The formatting check runs first. A pull request starts this workflow once, when it is opened or marked ready for
// review; after a later push, comment `/ci` or `run ci` on it (ci-command.yml).
workflows: zpit: {
	name: "zpit"
	on: {
		workflow_dispatch: null
		pull_request: {
			types: pipeline.#PullRequestTypes
			paths: ["zpit/**", ".github/workflows/zpit.yml"]
		}
		push: {
			branches: ["main"]
			paths:    ["zpit/**", ".github/workflows/zpit.yml"]
		}
	}
	concurrency: pipeline.#Concurrency & {#prefix: "zpit", #push: "ref"}
	jobs: {
		fmt: {
			if:                pipeline.#NotDraft
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 10
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupZig.ref
				with: version: "0.17.1"
			}, {
				name:                "Check Zig formatting"
				"working-directory": "zpit"
				run:                 "zig fmt --check src build.zig"
			}]
		}
		test: {
			needs:             "fmt"
			"runs-on":         "ubuntu-26.04"
			"timeout-minutes": 20
			steps: [{
				uses: shared.#Actions.checkout.ref
			}, {
				uses: shared.#Actions.setupZig.ref
				with: version: "0.17.1"
			}, {
				name: "LLVM tools (llvm-as, lli, opt)"
				run: """
					sudo apt-get update
					sudo apt-get install -y llvm
					llvm-as --version | head -1
					lli --version | head -1
					opt --version | head -1

					"""
			}, {
				name:                "zig build test"
				"working-directory": "zpit"
				run:                 "zig build test"
			}, {
				name: "pinned fixture score gate"
				run:  "zpit/ci.sh"
			}]
		}
		"manual-result": pipeline.#ManualResult & {needs: ["fmt", "test"]}
	}
}
