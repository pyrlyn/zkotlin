# The Linux arm64 toolchain of compiler/tests/linux-arm64/run.sh: what the CI job `linux-arm64` installs on its
# runner (docs/toolchain.md). No gcc: `cc` is clang.
FROM ubuntu:26.04
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      clang llvm libclang-rt-dev libmimalloc-dev libsqlite3-dev libc6-dev ca-certificates curl xz-utils python3 git \
 && rm -rf /var/lib/apt/lists/*
# Zig from ziglang.org, checked against the checksum of its download index.
ARG ZIG_VERSION=0.17.1
ARG ZIG_SHA256=a1546d5646eb184437918d6635ca6b762a0e889eac09cef720ee7a1ed3fe7795
RUN curl -fsSL -o /tmp/zig.tar.xz "https://ziglang.org/download/${ZIG_VERSION}/zig-aarch64-linux-${ZIG_VERSION}.tar.xz" \
 && echo "${ZIG_SHA256}  /tmp/zig.tar.xz" | sha256sum -c - \
 && mkdir -p /opt/zig && tar -xJf /tmp/zig.tar.xz -C /opt/zig --strip-components=1 && rm /tmp/zig.tar.xz \
 && ln -s /opt/zig/zig /usr/local/bin/zig
