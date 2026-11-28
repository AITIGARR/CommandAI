"""Train a tiny character n-gram intent classifier for offline Minecraft command requests.
No external dependencies. The exported integer-weight table is bundled in the mod.
"""
from collections import Counter
from pathlib import Path
import math

EXAMPLES = {
    'give': ['выдай алмаз', 'дай мне меч', 'нужен тотем', 'получить изумруд', 'выдать игроку предмет', 'дай команду выдать алмазы', 'положить в инвентарь меч', 'give minecraft:diamond', 'выдай 64 камня', 'дай алмазы игроку', 'получи незеритовый меч'],
    'summon': ['призови зомби', 'создай моба', 'заспавни крипера', 'появится дракон', 'поставь скелета', 'summon zombie', 'вызвать жителя', 'создать корову рядом', 'заcпавнить волка'],
    'tp': ['телепортируй меня', 'перемести игрока в координаты', 'перенеси всех на точку', 'тп на координаты', 'tp игрока', 'отправь игрока на 10 64 10', 'телепортация к месту'],
    'effect': ['дай эффект скорости', 'наложи регенерацию', 'сделай игрока невидимым', 'применить эффект силы', 'effect give speed', 'выдай бафф скорости', 'ускорь игроков', 'исцели игрока эффектом', 'эффект невидимости на 30 секунд'],
    'setblock': ['поставь блок камня', 'установи блок на координатах', 'замени один блок', 'setblock minecraft:stone', 'поставить один алмазный блок здесь'],
    'fill': ['заполни область камнем', 'замени область землей', 'построй куб из камня', 'fill minecraft:stone', 'заполни регион блоками'],
    'time': ['поставь день', 'сделай ночь', 'смени время на день', 'установи время на ночь', 'time set day', 'наступила ночь'],
    'weather': ['включи дождь', 'сделай ясную погоду', 'вызови грозу', 'убери дождь', 'поменяй погоду на дождливую', 'weather clear', 'дождь', 'гроза'],
    'gamemode': ['переведи в креатив', 'включи режим выживания', 'сменить режим игры', 'дай режим наблюдателя', 'gamemode creative', 'включить приключение'],
    'clear': ['очисти инвентарь игрока', 'удали все вещи', 'очистить инвентарь', 'clear inventory', 'забери предметы из инвентаря'],
    'kill': ['убей зомби', 'убить игрока', 'убери всех мобов', 'kill @e', 'удали сущностей', 'уничтожить крипера'],
    'experience': ['дай опыт игроку', 'прибавь уровни опыта', 'выдай 5 уровней', 'experience add', 'xp add', 'добавь опыт'],
    'say': ['скажи привет', 'отправь сообщение в общий чат', 'say hello', 'напиши в чат текст', 'сообщи всем добро пожаловать'],
}

STOP = ['дай команду ', 'сделай команду ', 'мне нужно ', 'пожалуйста ', 'хочу ', 'напиши команду ']

def grams(text):
    text = ' '.join(text.lower().split())
    return Counter(text[i:i+n] for n in (3, 4) for i in range(len(text)-n+1) if text[i:i+n].strip())

# Class centroids in TF-IDF space, with integer quantization for a tiny portable resource.
samples = {label: [grams(x) for x in examples + [prefix + x for x in examples for prefix in STOP]] for label, examples in EXAMPLES.items()}
df = Counter()
for examples in samples.values():
    for g in examples:
        df.update(g.keys())
total = sum(map(len, samples.values()))
idf = {g: math.log((total+1)/(n+1))+1 for g,n in df.items()}
lines = []
for label, examples in samples.items():
    centroid = Counter()
    for example in examples:
        values = {g: value*idf[g] for g,value in example.items()}
        norm = math.sqrt(sum(v*v for v in values.values()))
        for g,v in values.items(): centroid[g] += v / norm
    scale = math.sqrt(sum(v*v for v in centroid.values()))
    lines.extend(f'{label}\t{g}\t{round(10000*v/scale)}' for g,v in sorted(centroid.items()) if round(10000*v/scale) > 0)
path = Path('src/client/resources/assets/commandai/intents.tsv')
path.write_text('\n'.join(lines)+'\n', encoding='utf-8')
print(f'{len(EXAMPLES)} intents, {len(lines)} weights, {path.stat().st_size} bytes')
