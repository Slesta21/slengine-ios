#!/usr/bin/env python3
"""Reads a pull request without running any of it: does it stay within CONTRIBUTING.md?

usage: pr_check.py <base commit> <head commit>
Exit 1 = needs a closer look by Slesta. It is a help for the person who decides, not a proof that the code is harmless.
"""
import re, subprocess, sys

# Whoever changes these changes more than a look.
CLOSED = [
    (r"^\.github/", "workflows"), (r"^android-app/signing/|\.jks$", "signing"),
    (r"AndroidManifest\.xml$", "permissions"), (r"\.gradle(\.kts)?$|gradle\.properties$|gradle/", "build and libraries"),
    (r"/update/", "updates of the app"), (r"/network/|ApiClient\.kt$|DraftRequests\.kt$", "network"),
    (r"^android-app/(pr_check|neu)\.py$|^android-app/emulator/", "checks"), (r"^(LICENSE|README\.md|CONTRIBUTING\.md)$", "rules"),
    (r"/res/drawable/ic_|/res/values/", "name and logo"), (r"/vision/", "recognition"),
]
HOSTS = {"slesdrafts.com", "cdn.brawlify.com", "api.brawlapi.com", "github.com", "www.supercell.com", "supercell.com"}
WORDS = [
    (r"\b(HttpURLConnection|OkHttp\w*|Socket|WebView|URLConnection|DownloadManager)\b|\bURL\(", "opens a connection"),
    (r"\bRuntime\.getRuntime|ProcessBuilder|DexClassLoader|PathClassLoader|System\.load|Class\.forName|java\.lang\.reflect|getDeclared\w+", "runs or loads other code"),
    (r"\b(ClipboardManager|AccessibilityService|TelephonyManager|LocationManager|AccountManager|ContactsContract|ANDROID_ID|Settings\.Secure)\b", "reads data of the person"),
    (r"\bBase64\b", "hidden text (Base64)"),
    (r"\b(getSharedPreferences|openFileOutput|FileOutputStream)\b", "saves something"),
]
TEXT = (".kt", ".md", ".json", ".xml", ".txt", ".kts", ".py", ".swift", ".yml", ".sh", ".properties")
MAX_LINES = 2500


def git(*a):
    return subprocess.run(["git", *a], capture_output=True, check=True).stdout.decode("utf-8", "replace")


def check(files, added, removed_total=0):
    """files: [(status, path)], added: {path: [(line number, text)]}; gives back the findings as text."""
    out = []
    for status, path in files:
        for rule, what in CLOSED:
            if re.search(rule, path):
                out.append(f"changes {what}: `{path}`")
                break
        if status[0] != "D" and not path.lower().endswith(TEXT):
            out.append(f"file that cannot be read as text: `{path}`")
    total = 0
    for path, lines in added.items():
        total += len(lines)
        code = path.endswith((".kt", ".kts", ".swift", ".py", ".sh"))
        test = "/src/test" in path
        for n, text in lines:
            for host in re.findall(r"(?:https?|wss?)://([^/\s\"'`<>)\\]+)", text):
                if host.lower() not in HOSTS:
                    out.append(f"unknown address `{host[:80]}`: `{path}:{n}`")
            if re.search("[\u200b-\u200f\u202a-\u202e\u2060-\u2069]", text) and not path.endswith(".json"):
                out.append(f"invisible characters: `{path}:{n}`")
            if code and not test:
                for rule, what in WORDS:
                    if re.search(rule, text):
                        out.append(f"{what}: `{path}:{n}`")
            if len(text) > 1500 and not path.endswith(".json"):
                out.append(f"very long line: `{path}:{n}`")
    if total > MAX_LINES:
        out.append(f"{total} new lines: a lot for one pull request")
    return out


def read(base, head):
    span = f"{base}...{head}"
    raw = git("diff", "--no-renames", "--name-status", "-z", span).split("\0")
    files = list(zip(raw[0::2], raw[1::2]))
    added, path, n, header = {}, None, 0, False
    for line in git("-c", "core.quotepath=off", "diff", "--no-renames", "--no-color", "--no-ext-diff", "-U0", span).split("\n"):
        if line.startswith("diff --git "):
            header, path = True, None
        elif header and line.startswith("+++ "):
            path = line[6:].rstrip("\t") if line.startswith("+++ b/") else None
        elif line.startswith("@@"):
            header = False
            n = int(re.search(r"\+(\d+)", line).group(1))
        elif not header and line.startswith("+") and path:
            added.setdefault(path, []).append((n, line[1:]))
            n += 1
    return files, added


if __name__ == "__main__":
    files, added = read(*sys.argv[1:3])
    found = check(files, added)
    print(f"## Rules\n\n{len(files)} files, {sum(map(len, added.values()))} new lines.\n")
    if not found:
        print("Nothing stands out. The code still has to be read before it goes in.")
        sys.exit(0)
    print("Needs a closer look:\n")
    for f in found[:80]:
        print("- " + f)
    if len(found) > 80:
        print(f"- … and {len(found) - 80} more")
    sys.exit(1)
