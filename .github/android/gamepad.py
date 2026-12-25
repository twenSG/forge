"""Writes the commands of a virtual Xbox controller for the "uinput" tool of Android. usage: gamepad.py <button or seconds>..."""
import json
import sys

KEYS = {'A': 304, 'B': 305, 'X': 307, 'Y': 308, 'L1': 310, 'R1': 311, 'L2': 312, 'R2': 313, 'SELECT': 314, 'START': 315}
HAT = {'LEFT': (16, -1), 'RIGHT': (16, 1), 'UP': (17, -1), 'DOWN': (17, 1)}


def out(command, **data):
    print(json.dumps({'id': 1, 'command': command, **data}), flush=True)


def inject(kind, code, value):
    out('inject', events=[kind, code, value, 0, 0, 0])


axes = {code: 32767 for code in (0, 1, 2, 5)}
axes.update({16: 1, 17: 1})
out('register', name='Thor Test Controller', vid=0x045e, pid=0x028e, bus='usb',
    configuration=[{'type': 100, 'data': [1, 3]}, {'type': 101, 'data': sorted(KEYS.values()) + [317, 318]}, {'type': 103, 'data': sorted(axes)}],
    abs_info=[{'code': c, 'info': {'value': 0, 'minimum': -m, 'maximum': m, 'fuzz': 0, 'flat': 0, 'resolution': 0}} for c, m in sorted(axes.items())])
for word in sys.argv[1:]:
    hold = 80
    if ':' in word:
        word, hold = word.split(':')
    if word in KEYS:
        inject(1, KEYS[word], 1)
        out('delay', duration=int(hold))
        inject(1, KEYS[word], 0)
        out('delay', duration=700)
    elif word in HAT:
        code, value = HAT[word]
        inject(3, code, value)
        out('delay', duration=int(hold))
        inject(3, code, 0)
        out('delay', duration=400)
    else:
        out('delay', duration=int(float(word) * 1000))
