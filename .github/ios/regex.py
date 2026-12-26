"""The regular expressions of the iPhone's Java are older: \\h and \\R stop the app ("Unrecognized backslash").
Only for the build, this writes them in the Java sources in a form that every Java knows. Run it in the repository."""
import pathlib
import re

SPACES = r' \\t\\u00A0\\u1680\\u180E\\u2000-\\u200A\\u202F\\u205F\\u3000'
BREAKS = r'(?:\\r\\n|[\\n\\u000B\\f\\r\\u0085\\u2028\\u2029])'
MODULES = ('forge-core/src/main', 'forge-game/src/main', 'forge-ai/src/main', 'forge-gui/src/main', 'forge-gui-mobile/src', 'forge-gui-ios/src')
LITERAL = re.compile(r'"(?:[^"\\\n]|\\.)*"')
PART = re.compile(r'\\\\\\\\|\\\\.|\\.|.', re.S)  # an escaped backslash of the expression, an escape of it, one of Java, a character


def expression(match):
    text = match.group()
    if r'\\h' not in text and r'\\R' not in text and not re.search(r'\\\\[HVXKN]', text):
        return text
    result, in_class = '', False
    for part in PART.findall(text):
        if part == r'\\h':
            part = SPACES if in_class else '[' + SPACES + ']'
        elif part == r'\\R' and not in_class:
            part = BREAKS
        elif re.fullmatch(r'\\\\[HVXKNR]', part):
            print('::warning::The iPhone may not know ' + part[1:] + ' in ' + text)
        elif part == '[':
            in_class = True
        elif part == ']':
            in_class = False
        result += part
    return result


def main():
    for module in MODULES:
        for path in sorted(pathlib.Path(module).rglob('*.java')):
            old = path.read_bytes().decode('utf-8')
            lines = [line if line.lstrip().startswith(('//', '*', '/*')) else LITERAL.sub(expression, line) for line in old.split('\n')]
            new = '\n'.join(lines)
            if new != old:
                path.write_bytes(new.encode('utf-8'))
                print('changed', path)


if __name__ == '__main__':
    main()
