# SPDX-License-Identifier: Apache-2.0
"""QR Model 2 byte mode, error correction M, versions 1 through 10."""

from itertools import groupby

# Total codewords, error correction codewords per block, and number of blocks.
BLOCKS = (
    (26, 10, 1), (44, 16, 1), (70, 26, 1), (100, 18, 2), (134, 24, 2),
    (172, 16, 4), (196, 18, 4), (242, 22, 4), (292, 22, 5), (346, 26, 5),
)
ALIGNMENT = (
    (), (6, 18), (6, 22), (6, 26), (6, 30), (6, 34),
    (6, 22, 38), (6, 24, 42), (6, 26, 46), (6, 28, 50),
)
MASKS = (
    lambda x, y: (x + y) % 2 == 0,
    lambda x, y: y % 2 == 0,
    lambda x, y: x % 3 == 0,
    lambda x, y: (x + y) % 3 == 0,
    lambda x, y: (x // 3 + y // 2) % 2 == 0,
    lambda x, y: (x * y) % 2 + (x * y) % 3 == 0,
    lambda x, y: ((x * y) % 2 + (x * y) % 3) % 2 == 0,
    lambda x, y: ((x + y) % 2 + (x * y) % 3) % 2 == 0,
)


def _multiply(left, right):
    result = 0
    while right:
        if right & 1:
            result ^= left
        right >>= 1
        left <<= 1
        if left & 0x100:
            left ^= 0x11D
    return result


def reed_solomon(data, degree):
    generator = [1]
    root = 1
    for _ in range(degree):
        generator = [left ^ _multiply(right, root)
                     for left, right in zip(generator + [0], [0] + generator, strict=True)]
        root = _multiply(root, 2)
    remainder = [0] * degree
    for byte in data:
        factor = byte ^ remainder[0]
        remainder = [value ^ _multiply(coefficient, factor)
                     for value, coefficient in zip(remainder[1:] + [0], generator[1:], strict=True)]
    return bytes(remainder)


def _codewords(payload, version):
    total, degree, count = BLOCKS[version - 1]
    capacity = total - degree * count
    count_bits = 8 if version < 10 else 16
    bits = f"0100{len(payload):0{count_bits}b}" + "".join(f"{byte:08b}" for byte in payload)
    bits += "0" * min(4, capacity * 8 - len(bits))
    bits += "0" * (-len(bits) % 8)
    data = bytes(int(bits[index:index + 8], 2) for index in range(0, len(bits), 8))
    pad_count = capacity - len(data)
    data += (b"\xec\x11" * ((pad_count + 1) // 2))[:pad_count]

    short, extra = divmod(capacity, count)
    blocks = []
    for index in range(count):
        length = short + (index >= count - extra)
        blocks.append(data[:length])
        data = data[length:]
    checks = [reed_solomon(block, degree) for block in blocks]
    return bytes(block[index] for group in (blocks, checks)
                 for index in range(max(map(len, group))) for block in group if index < len(block))


def _bch(value, polynomial, degree):
    remainder = value << degree
    while remainder.bit_length() > degree:
        remainder ^= polynomial << (remainder.bit_length() - degree - 1)
    return (value << degree) | remainder


def format_bits(mask):
    # Level M has format indicator 00.
    return _bch(mask, 0x537, 10) ^ 0x5412


def version_bits(version):
    return _bch(version, 0x1F25, 12)


def _format(matrix, mask):
    size = len(matrix)
    bits = format_bits(mask)
    first = [(8, y) for y in range(6)] + [(8, 7), (8, 8), (7, 8)] + [(x, 8) for x in range(5, -1, -1)]
    second = [(size - 1 - index, 8) for index in range(8)] + [(8, y) for y in range(size - 7, size)]
    for positions in (first, second):
        for index, (x, y) in enumerate(positions):
            matrix[y][x] = (bits >> index) & 1
    matrix[size - 8][8] = 1


def _functions(version):
    size = 4 * version + 17
    matrix = [[None] * size for _ in range(size)]
    for index in range(size):
        matrix[6][index] = matrix[index][6] = 1 - index % 2
    corners = ((3, 3), (size - 4, 3), (3, size - 4))
    for x, y in corners:
        for row in range(max(0, y - 4), min(size, y + 5)):
            for col in range(max(0, x - 4), min(size, x + 5)):
                matrix[row][col] = int(max(abs(row - y), abs(col - x)) not in (2, 4))
    centers = ALIGNMENT[version - 1]
    if centers:
        first, last = centers[0], centers[-1]
        for y in centers:
            for x in centers:
                if (x, y) in ((first, first), (last, first), (first, last)):
                    continue
                for dy in range(-2, 3):
                    for dx in range(-2, 3):
                        matrix[y + dy][x + dx] = int(max(abs(dx), abs(dy)) != 1)
    if version >= 7:
        bits = version_bits(version)
        for index in range(18):
            x, y = size - 11 + index % 3, index // 3
            matrix[y][x] = matrix[x][y] = (bits >> index) & 1
    _format(matrix, 0)
    return matrix


def _positions(matrix):
    size = len(matrix)
    upward = True
    for right in range(size - 1, 0, -2):
        if right <= 6:
            right -= 1
        for y in (range(size - 1, -1, -1) if upward else range(size)):
            for x in (right, right - 1):
                if matrix[y][x] is None:
                    yield x, y
        upward = not upward


def _line_penalty(line):
    runs = [(color, sum(1 for _ in values)) for color, values in groupby(line)]
    penalty = sum(length - 2 for _, length in runs if length >= 5)
    if runs[0][0]:
        runs.insert(0, (0, 0))
    if runs[-1][0]:
        runs.append((0, 0))
    lengths = [length for _, length in runs]
    lengths[0] += len(line)
    lengths[-1] += len(line)
    for index in range(1, len(lengths) - 5, 2):
        unit = lengths[index]
        if lengths[index:index + 5] == [unit, unit, 3 * unit, unit, unit]:
            left, right = lengths[index - 1], lengths[index + 5]
            penalty += 40 * ((left >= 4 * unit and right >= unit) + (right >= 4 * unit and left >= unit))
    return penalty


def _penalty(matrix):
    size = len(matrix)
    score = sum(map(_line_penalty, matrix)) + sum(map(_line_penalty, zip(*matrix, strict=True)))
    score += 3 * sum(matrix[y][x] == matrix[y][x + 1] == matrix[y + 1][x] == matrix[y + 1][x + 1]
                     for y in range(size - 1) for x in range(size - 1))
    total = size * size
    score += 10 * (abs(sum(map(sum, matrix)) * 20 - total * 10) // total)
    return score


def encode(payload: bytes):
    for version, (total, degree, count) in enumerate(BLOCKS, start=1):
        if len(payload) * 8 + (12 if version < 10 else 20) <= (total - degree * count) * 8:
            break
    else:
        raise ValueError("QR byte payload exceeds version 10-M")
    functions = _functions(version)
    codewords = _codewords(payload, version)
    bits = iter((byte >> shift) & 1 for byte in codewords for shift in range(7, -1, -1))
    data = [(x, y, next(bits, 0)) for x, y in _positions(functions)]
    matrices = []
    for mask, predicate in enumerate(MASKS):
        matrix = [row.copy() for row in functions]
        _format(matrix, mask)
        for x, y, bit in data:
            matrix[y][x] = bit ^ predicate(x, y)
        matrices.append(matrix)
    return min(matrices, key=_penalty)


def render(payload: bytes):
    matrix = encode(payload)
    border = [0] * (len(matrix) + 8)
    rows = [border] * 4 + [[0] * 4 + row + [0] * 4 for row in matrix] + [border] * 4
    # Two rows per character keep a version 10 symbol within 65 columns.
    rows.append(border)
    cells = {(top, bottom): f"\x1b[{30 if top else 37};{40 if bottom else 47}m▀"
             for top in (0, 1) for bottom in (0, 1)}
    return "\n".join("".join(cells[colors] for colors in zip(top, bottom, strict=True)) + "\x1b[0m"
                     for top, bottom in zip(rows[::2], rows[1::2], strict=True))
