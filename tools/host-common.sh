# Shared deployment CLI helpers. Callers supply explicit directories.
die() { printf '%s\n' "$*" >&2; exit 1; }

source_sync() {
    local script=$1 source=$2 production=$3 access=rw
    shift 3
    local -a src=(--source) dst=(--production)
    # Support the positional source and destination interface of a sibling CLI.
    if ! grep -qE -- '--source|source: *\{' "$script"; then src=(); dst=(); fi
    if command -v node >/dev/null; then
        node "$script" "${src[@]}" "$source" "${dst[@]}" "$production" "$@"
    else
        if [[ " $* " == *' --check '* ]]; then access=ro; fi
        docker run --rm --label cc-bot.debug=true --user "$(id -u):$(id -g)" \
            -v "$script:/sync.mjs:ro" -v "$source:/source:ro" -v "$production:/production:$access" \
            node:24-bookworm-slim node /sync.mjs "${src[@]}" /source "${dst[@]}" /production "$@"
    fi
}

# Compose diagnostics and application logs can repeat a value from the environment file.
redact_output() {
    python3 -u -c '
import re, sys
from pathlib import Path
values = set()
for name in sys.argv[1:]:
    path = Path(name)
    if path.is_file() and not path.is_symlink():
        for line in path.read_text().splitlines():
            key, _, raw = line.partition("=")
            if re.search(r"SECRET|PASSWORD|TOKEN|CLIENT_KEYS", key, re.I):
                value = re.split(r"\s+#", raw.strip())[0].strip().strip(chr(34) + chr(39))
                if value:
                    values.add(value)
for line in sys.stdin:
    for value in values:
        line = line.replace(value, "[redacted]")
    sys.stdout.write(line)
' "$@"
}
