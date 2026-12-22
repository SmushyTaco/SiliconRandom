#!/bin/sh
# Copyright 2026 Nikan Radan
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Run from the platform-tests directory. FreeBSD sends its report back to the host first.
set -eu

report=instruction-report.md
publish() {
    if [ ! -s "$report" ]; then
        echo "::warning::No instruction diagnostic report was produced"
        return
    fi
    tee -a "$GITHUB_STEP_SUMMARY" < "$report"
    while IFS= read -r row; do
        case "$row" in
            *'| Review |') echo "::warning::Check instruction detection $row" ;;
        esac
    done < "$report"
}

if [ "${1:-}" = report ]; then
    publish
    exit 0
fi

classpath='tests:lib/*'
case "$(uname -s)" in
    MINGW*|MSYS*)
        classpath='tests;lib/*'
        case "$RUNNER_ARCH" in
            ARM64) probe=ci-rng-aarch64.exe ;;
            X64) probe=ci-rng-x86_64.exe ;;
            *) exit 1 ;;
        esac
        model=$(powershell.exe -NoProfile -NonInteractive -Command '(Get-CimInstance Win32_Processor | Select-Object -First 1).Name' || true)
        ;;
    *)
        probe=./ci-rng
        if ! cc -std=gnu17 -O2 -Wall -Wextra -Werror ci-rng.c -o "$probe"; then
            echo "::warning::Could not compile the instruction diagnostic"
            exit 1
        fi
        case "$(uname -s)" in
            Darwin) model=$(sysctl -n machdep.cpu.brand_string || sysctl -n hw.model || true) ;;
            FreeBSD) model=$(sysctl -n hw.model || true) ;;
            Linux) model=$(LC_ALL=C lscpu | awk -F: '/^Model name:/ { print $2; exit }') ;;
        esac
        ;;
esac

export SR_CPU_MODEL="${model:-Unknown}"
if ! "${JAVA:-java}" --enable-native-access=ALL-UNNAMED -cp "$classpath" \
    com.smushytaco.siliconrandom.internal.ffm.InstructionDiagnostic "$probe" "$report"; then
    echo "::warning::Could not run the instruction diagnostic"
    exit 1
fi
if [ "${1:-}" != guest ]; then
    publish
fi
