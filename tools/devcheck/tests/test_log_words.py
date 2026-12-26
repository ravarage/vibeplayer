"""Every log line a check waits for must still be one the app writes: a reworded log would only fail on the phone."""
import ast
import re
import unittest
from pathlib import Path

DEVCHECK = Path(__file__).resolve().parents[1]
ROOT = DEVCHECK.parents[1]
READS = {"wait", "find", "find_all"}
ANY = None  # a place in a template that the app fills in
NOT_OURS = {": OPEN_AUDIO_EFFECT_CONTROL_SESSION",  # the end of Android's own name for the action
            "shader compile log (status=0): "}  # mpv


def templates(source):
    """The string literals of a Kotlin or C file, as lists of characters with ANY where a value goes."""
    found, i = [], 0
    while i < len(source):
        if source.startswith("//", i):
            i = source.find("\n", i) if "\n" in source[i:] else len(source)
        elif source.startswith("/*", i):
            i = source.index("*/", i) + 2
        elif source[i] == "'":
            i += 4 if source[i + 1] == "\\" else 3
        elif source[i] == '"':
            text, i = _literal(source, i + 1, found)
            found.append(text)
        else:
            i += 1
    return found


def _literal(s, i, found):
    raw = s.startswith('""', i) and s[i + 2:i + 3] != ")"
    if raw:
        end = s.index('"""', i + 2)
        return list(s[i + 2:end]), end + 3
    text = []
    while s[i] != '"':
        if s[i] == "\\":
            text.append(s[i + 1])
            i += 2
        elif s.startswith("${", i):
            depth, i = 1, i + 2
            while depth:
                if s[i] == '"':
                    inner, i = _literal(s, i + 1, found)
                    found.append(inner)
                    continue
                depth += {"{": 1, "}": -1}.get(s[i], 0)
                i += 1
            text.append(ANY)
        elif value := re.compile(r"\$\w+|%(?:s|d|lld|ld|zu|\.?\d*f)").match(s, i):
            text.append(ANY)
            i = value.end()
        else:
            text.append(s[i])
            i += 1
    return text, i + 1


def literal_parts(pattern):
    """The parts of a regular expression that are plain text."""
    pattern = re.sub(r"\(\?:[^()]*(?:\\\([^()]*)?\)\?", ".", pattern).replace("(?:", "(")  # what may be missing says nothing
    parts, text, i = [], "", 0
    while i < len(pattern):
        c = pattern[i]
        if c == "\\" and not pattern[i + 1].isalnum():
            text += pattern[i + 1]
            i += 2
            continue
        if c == "\\" or c in ".[]()|^$*+?{}":
            if c in "*?{":
                text = text[:-1]
            parts.append(text)
            text = ""
            i = pattern.index("]", i + 2) if c == "[" else pattern.index("}", i) if c == "{" else i + (c == "\\")
        else:
            text += c
        i += 1
    return [p for p in parts + [text] if len(p.strip()) >= 4]


def can_write(part, template):
    """Whether [part] can be inside what [template] becomes, at least a third of it as plain text."""
    states = {(at, 0) for at in range(len(template))}
    for c in part:
        following = set()
        for at, plain in states:
            while at < len(template) and template[at] is ANY:
                following.add((at, plain))
                at += 1
            if at < len(template) and template[at] == c:
                following.add((at + 1, plain + 1))
        states = following
    return any(plain * 3 >= len(part) for _, plain in states)


def waited_for():
    for file in sorted(DEVCHECK.glob("*.py")):
        for node in ast.walk(ast.parse(file.read_text())):
            if isinstance(node, ast.Call) and isinstance(node.func, ast.Attribute) and node.func.attr in READS and node.args \
                    and ast.unparse(node.func.value).endswith("log"):
                for text in ast.walk(node.args[0]):
                    if isinstance(text, ast.Constant) and isinstance(text.value, str):
                        yield f"{file.name}:{node.lineno}", re.sub(r"[\w:/]+\\\.(?:mkv|srt)", ".", text.value.replace("%s", "."))


class LogWordsTest(unittest.TestCase):
    maxDiff = None

    def test_the_app_writes_what_the_checks_wait_for(self):
        written = [t for part in ("app/src/main", "app/src/debug", "player/src/main") for ending in ("kt", "c")
                   for f in (ROOT / part).rglob("*." + ending) for t in templates(f.read_text()) if len(t) >= 4]
        waited = list(waited_for())
        self.assertGreater(len(waited), 50)
        missing = [f"{where}: {part!r}" for where, pattern in waited for part in literal_parts(pattern)
                   if part not in NOT_OURS and not any(can_write(part, t) for t in written)]
        self.assertEqual([], missing)

    def test_a_reworded_line_is_noticed(self):
        now = templates('Log.i("VP", "Swipe seek commit: start=${swipe.startMs}, target=$x")')
        self.assertTrue(any(can_write("Swipe seek commit: start=5", t) for t in now))
        self.assertFalse(any(can_write("Swipe seek commit: deltaSec=", t) for t in now))


if __name__ == "__main__":
    unittest.main()
