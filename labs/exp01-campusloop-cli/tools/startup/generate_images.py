"""Build-only Sixel study, using coordinates exported from the production Java model."""
from pathlib import Path
from math import cos, sin, pi, hypot
import argparse
import json
import re
from PIL import Image, ImageDraw

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--geometry', type=Path, required=True)
parser.add_argument('--output', type=Path, required=True)
parser.add_argument('--preview', type=Path, required=True)
args = parser.parse_args()
OUT = args.output
PREVIEW = args.preview
OUT.mkdir(parents=True, exist_ok=True)
PREVIEW.mkdir(parents=True, exist_ok=True)
WIDTH, HEIGHT, SS = 208, 258, 4
BACKGROUND, BODY, LID = '#0C0C0C', '#FFC15A', '#FFD080'
SCALE = WIDTH / 250


def local(point):
    return ((point[0] - 90) * SCALE * SS, (point[1] - 60) * SCALE * SS)


def render(scene):
    image = Image.new('RGB', (WIDTH * SS, HEIGHT * SS), BACKGROUND)
    draw = ImageDraw.Draw(image)

    def path(points, color, width=2.0, closed=False):
        points = list(points) + ([points[0]] if closed else [])
        curved = []
        for index, (a, b) in enumerate(zip(points, points[1:])):
            length = max(.1, hypot(b[0] - a[0], b[1] - a[1]))
            bow = -.65 if index % 2 == 0 else .65
            control = ((a[0] + b[0])/2 - (b[1]-a[1])/length*bow,
                       (a[1] + b[1])/2 + (b[0]-a[0])/length*bow)
            for step in range(25):
                t = step / 24
                curved.append(local(((1-t)**2*a[0] + 2*(1-t)*t*control[0] + t*t*b[0],
                                     (1-t)**2*a[1] + 2*(1-t)*t*control[1] + t*t*b[1])))
        draw.line(curved, fill=color, width=round(width * SS), joint='curve')

    for points in scene['body']:
        path(points, BODY)
    # Closed lids also exist in the first frame, with their shared centre seam.
    for points in scene['lids']:
        draw.polygon(list(map(local, points)), fill=BACKGROUND)
        path(points, LID, closed=True)
    for center in scene['eyes']:
        cx, cy = local(center)
        for index in range(8):
            angle = -pi/2 + index * pi/4
            x, y = cx + 5.4*SS*cos(angle), cy + 5.4*SS*sin(angle)
            radius = .95 * SS
            draw.ellipse((x-radius, y-radius, x+radius, y+radius), fill=BODY)
    return image.resize((WIDTH, HEIGHT), Image.Resampling.LANCZOS)


def run_length(values):
    result, start = [], 0
    while start < len(values):
        end = start + 1
        while end < len(values) and values[end] == values[start]:
            end += 1
        count, character = end - start, chr(63 + values[start])
        result.append(f'!{count}{character}' if count > 3 else character * count)
        start = end
    return ''.join(result)


def encode(image):
    indexed = image.quantize(colors=64, method=Image.Quantize.MEDIANCUT)
    palette, pixels = indexed.getpalette(), indexed.tobytes()
    colors = sorted(set(pixels))
    parts = [f'\x1bP0;0;0q"1;1;{WIDTH};{HEIGHT}']
    for color in colors:
        rgb = [round(palette[3*color+i] * 100 / 255) for i in range(3)]
        parts.append(f'#{color};2;{rgb[0]};{rgb[1]};{rgb[2]}')
    for band in range(0, HEIGHT, 6):
        planes = {}
        for dy in range(min(6, HEIGHT-band)):
            offset = (band + dy) * WIDTH
            for x in range(WIDTH):
                color = pixels[offset+x]
                planes.setdefault(color, [0]*WIDTH)[x] |= 1 << dy
        for color, values in sorted(planes.items()):
            parts.append(f'#{color}' + run_length(values) + '$')
        parts.append('-')
    parts.append('\x1b\\')
    data = ''.join(parts)
    assert decode(data) == pixels, 'Sixel encoding must preserve every palette-index pixel'
    return data, indexed.convert('RGB')


def decode(data):
    # Independent parser checks the emitted payload, including repeated columns.
    body = re.sub(r'^\x1bP[^q]*q"\d+;\d+;\d+;\d+', '', data[:-2])
    pixels = bytearray(WIDTH * HEIGHT)
    x = y = color = 0
    tokens = re.finditer(r'#(\d+)(?:;2;\d+;\d+;\d+)?|!(\d+)([?-~])|([?$-~])', body)
    for match in tokens:
        token = match.group(0)
        if token.startswith('#'):
            color = int(match.group(1))
        elif token == '$':
            x = 0
        elif token == '-':
            x, y = 0, y + 6
        else:
            count = int(match.group(2)) if token.startswith('!') else 1
            bits = ord(match.group(3) if token.startswith('!') else token) - 63
            for _ in range(count):
                for dy in range(6):
                    if bits & (1 << dy) and 0 <= x < WIDTH and y+dy < HEIGHT:
                        pixels[(y+dy)*WIDTH+x] = color
                x += 1
    return bytes(pixels)


scenes = json.loads(args.geometry.read_text(encoding='utf-8'))
frames = []
for index, scene in enumerate(scenes):
    payload, frame = encode(render(scene))
    (OUT / f'frame-{index:02d}.six').write_text(payload, encoding='ascii')
    frames.append(frame)
frames[0].save(PREVIEW / 'closed.png')
frames[-1].save(PREVIEW / 'open.png')
frames[0].save(PREVIEW / 'smooth-carton.gif', save_all=True, append_images=frames[1:],
               duration=[500] + [40]*19 + [2300], loop=2, disposal=2)
print(json.dumps({'frames': len(frames), 'width': WIDTH, 'height': HEIGHT,
                  'source': 'production Java geometry', 'sixel_round_trip': 'passed',
                  'closed_seam': True, 'opening_degrees': scenes[-1]['angle'],
                  'eye_points_each': 8}, ensure_ascii=False))
