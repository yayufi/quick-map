#!/usr/bin/env python3
"""Turn RuneLite's World Map plugin data into the names on this map's icons. Never run by the plugin.

Example, with the RuneLite 1.13.10 client and its dependencies on the class path:
  java -cp <class path> tools/DumpWorldMapPlugin.java rl.tsv
  python3 tools/build_map_tips.py rl.tsv <folder with the plugin's PNGs>
Needs Pillow. Run it again after build_landmarks.py, because a tip belongs to a landmark's exact position.
"""
import collections
from pathlib import Path
import re
import sys

from PIL import Image

RESOURCES = Path(__file__).resolve().parent.parent / 'src/main/resources/com/quickmap'
CELL, COLUMNS = 15, 12
CREDIT = "# From RuneLite 1.13.10's World Map plugin (BSD 2-Clause, see LICENSE-runelite). Built by tools/build_map_tips.py.\n"
# The native categories each list belongs to, and the skill behind its levels.
CATEGORIES = {
    'AgilityCourseLocation': ('1098', ''), 'DungeonLocation': ('1062', ''), 'FarmingPatchLocation': ('1101', ''),
    'FishingSpotLocation': ('1077', ''), 'HunterAreaLocation': ('1111', ''), 'MinigameLocation': ('1087', ''),
    'MiningSiteLocation': ('1058', ''), 'MooringLocation': ('2393', 'Sailing'), 'RareTreeLocation': ('1085', 'Woodcutting'),
    'SalvagingSpotLocation': ('2388', 'Sailing'), 'TransportationPointLocation': ('1104', ''),
    'AgilityShortcut': ('1117 2505', 'Agility')}
DETAILS = ('FishingSpotLocation', 'HunterAreaLocation', 'MiningSiteLocation')
KINDS = {'NORMAL_MAGIC': 'Standard spells', 'ANCIENT_MAGICKS': 'Ancient spells', 'LUNAR_MAGIC': 'Lunar spells',
         'ARCEUUS_MAGIC': 'Arceuus spells', 'JEWELLERY': 'Jewellery teleports', 'SCROLL': 'Teleport scrolls',
         'OTHER': 'Other teleports'}


def distance(a, b):
    return max(abs(a[0] - b[0]), abs(a[1] - b[1]))


def rows(path):
    with open(path, encoding='utf-8') as lines:
        return [line.rstrip('\n').split('\t') for line in lines if not line.startswith('#')]


def split_level(text):
    """RuneLite writes a level into most names: "Yew tree - Level 60"."""
    return re.sub(r'\s*-\s*Level \d+$', '', text).strip()


class Tip:
    def __init__(self, row, fish):
        self.type, self.at = row[0], (int(row[1]), int(row[2]))
        text = row[5].replace('Farming patch - ', '')
        self.lines = [part.strip() for part in text.split('<br>')]
        if self.type == 'FishingSpotLocation':
            self.lines = [fish.get(part.strip(), part.strip()) for part in text.split(' / ')]
        self.name = '' if self.type in DETAILS else split_level(text)
        level, skill = row[4], CATEGORIES.get(self.type, ('', ''))[1]
        self.needs = f'{level} {skill}' if skill and level and int(level) > 1 else ''
        self.detail = ', '.join(self.lines) if self.type in DETAILS else ''
        self.target = tuple(map(int, row[6].split()[:2])) if row[6] else None
        self.icon = row[8]
        self.own = row[9] == 'true'


def match(tips, marks):
    """Pair each tip with one landmark: on it, 64 tiles off where RuneLite uses another chart, then the nearest left."""
    pairs, free = {}, dict.fromkeys(marks)
    for close in (lambda t, m: distance(t.at, m) <= 2, lambda t, m: t.at[0] == m[0] and abs(t.at[1] - m[1]) == 64,
                  lambda t, m: distance(t.at, m) <= 12):
        for tip in tips:
            if tip in pairs:
                continue
            near = min((m for m in free if close(tip, m)), key=lambda m: distance(tip.at, m), default=None)
            if near:
                pairs[tip] = near
                del free[near]
    return pairs


def main(dump, pictures):
    data = rows(dump)
    fish = {row[1]: row[2] for row in data if row[0] == 'Fish'}
    tips = [Tip(row, fish) for row in data if row[0] != 'Fish']
    marks = collections.defaultdict(dict)
    for row in rows(RESOURCES / 'data/landmarks.tsv'):
        # LocalMapIndex moves every landmark one tile east.
        marks[row[4]][int(row[1]) + 1, int(row[2]), int(row[0])] = row

    transports = [mark for mark, row in marks['1104'].items() if not row[7].startswith('Fairy ring')]
    out, loose, missed = [], [], []
    for type_, (categories, _) in CATEGORIES.items():
        places = {}
        for category in categories.split():
            places.update({mark: (category, row) for mark, row in marks[category].items()})
        mine = [tip for tip in tips if tip.type == type_ and not (tip.own and type_ == 'MiningSiteLocation')]
        pairs = match(mine, places)
        for tip in mine:
            category = categories.split()[0]
            if tip not in pairs:
                missed.append((type_, tip.at, tip.lines))
                x, y, map_ = *tip.at, -1
            else:
                (x, y, map_), (category, row) = pairs[tip], places[pairs[tip]]
                # Keep the landmark's own name, which is usually longer. It doesn't say which way a boat goes.
                if row[6] != row[7] and not tip.target:
                    tip.name = ''
            target = ''
            if tip.target:
                # Point at the arrival's icon, so the map can ring it.
                here = pairs.get(tip, tip.at)
                near = min((m for m in transports if m != here), key=lambda m: distance(tip.target, m))
                target = '{} {}'.format(*(near if distance(near, tip.target) <= 12 else tip.target))
            course = 'rooftop_course_icon.png' if type_ == 'AgilityCourseLocation' and tip.own else ''
            if tip.name or tip.detail or tip.needs or target or course:
                (out if map_ >= 0 else loose).append((map_, x, y, category, tip.name, tip.detail, tip.needs, target, course))

    icons = []
    for tip in tips:
        if tip.type == 'MiningSiteLocation' and tip.own:
            icons.append((*tip.at, 'Mining site', 'Mining site', tip.detail, '', ''))
        elif tip.type == 'RunecraftingAltarLocation':
            level = next(row[4] for row in data if row[0] == tip.type and (int(row[1]), int(row[2])) == tip.at)
            icons.append((*tip.at, 'Runecrafting altar', tip.name, '', f'{level} Runecraft', tip.icon))
        elif tip.type == 'TeleportLocationData':
            kind = next(row[7] for row in data if row[0] == tip.type and (int(row[1]), int(row[2])) == tip.at)
            text = re.sub(r'\s+', ' ', re.sub(r'^\s*(Ancient|Lunar|Arceuus) -\s+', '', tip.lines[0])).strip()
            level = re.search(r' - lvl (\d+)$', text)
            icons.append((*tip.at, KINDS[kind], text[:level.start()] + ' teleport' if level else text, '',
                          f'{level[1]} Magic' if level else '', tip.icon))

    names = sorted({row[-1] for row in out + loose + icons if row[-1]})
    sheet = Image.new('RGBA', (COLUMNS * CELL, -(-len(names) // COLUMNS) * CELL))
    for i, name in enumerate(names):
        picture = Image.open(Path(pictures) / name).convert('RGBA')
        sheet.paste(picture, (i % COLUMNS * CELL + (CELL - picture.width) // 2,
                              i // COLUMNS * CELL + (CELL - picture.height) // 2))
    sheet.save(RESOURCES / 'teleports.png', optimize=True)

    def write(name, header, lines):
        with open(RESOURCES / 'data' / name, 'w', encoding='utf-8', newline='\n') as file:
            file.write(CREDIT + header)
            for line in lines:
                file.write('\t'.join(str(names.index(v)) if i == len(line) - 1 and v else str(v)
                                     for i, v in enumerate(line)) + '\n')

    write('map-tips.tsv', '# map x y category name details level [destination x y] [picture]. Map -1: not on a landmark.\n',
          sorted(out) + sorted(loose))
    write('map-icons.tsv', '# x y kind name details level [picture]\n', icons)
    print(len(out), 'tips,', len(icons), 'icons,', len(names), 'pictures. Not on a landmark:')
    print(*missed, sep='\n')


if __name__ == '__main__':
    main(*sys.argv[1:])
