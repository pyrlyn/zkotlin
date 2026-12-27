package ci

import (
	"github.com/pyrlyn/ci/pipeline"
)

workflows: "ci-command": pipeline.#CommandWorkflow & {#workflows: "compiler.yml zpit.yml"}
