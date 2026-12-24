"""Draws Nutrition Facts labels the way they're printed, to have something to scan."""
from PIL import Image, ImageDraw, ImageFont

CANADIAN = [('h', 'Nutrition Facts', ''), ('h', 'Valeur nutritive', ''), ('s', 'Per 1 cup (240 mL)', ''), ('s', 'pour 1 tasse (240 mL)', ''), ('c', 'Calories 210', '% Daily Value*'), ('s', '', '% valeur quotidienne*'),
            ('b', 'Fat / Lipides 8 g', '11 %'), ('i', 'Saturated / saturés 1 g', '5 %'), ('i', '+ Trans / trans 0 g', ''), ('b', 'Carbohydrate / Glucides 27 g', ''), ('i', 'Fibre / Fibres 4 g', '14 %'), ('i', 'Sugars / Sucres 12 g', '12 %'),
            ('b', 'Protein / Protéines 9 g', ''), ('b', 'Cholesterol / Cholestérol 0 mg', ''), ('b', 'Sodium 120 mg', '5 %'), ('s', 'Potassium 400 mg', '9 %'), ('s', 'Calcium 300 mg', '23 %'), ('s', 'Iron / Fer 1.5 mg', '8 %')]
AMERICAN = [('h', 'Nutrition Facts', ''), ('s', '8 servings per container', ''), ('b', 'Serving size', '2/3 cup (55g)'), ('s', 'Amount per serving', ''), ('c', 'Calories', '230'), ('s', '', '% Daily Value*'),
            ('b', 'Total Fat 8g', '10%'), ('i', 'Saturated Fat 1g', '5%'), ('i', 'Trans Fat 0g', ''), ('b', 'Cholesterol 0mg', '0%'), ('b', 'Sodium 160mg', '7%'), ('b', 'Total Carbohydrate 37g', '13%'), ('i', 'Dietary Fiber 4g', '14%'),
            ('i', 'Total Sugars 12g', ''), ('i', '  Includes 10g Added Sugars', '20%'), ('b', 'Protein 3g', ''), ('s', 'Vitamin D 2mcg', '10%'), ('s', 'Calcium 260mg', '20%')]


def draw(rows, path, angle=0, wide=1000):
    sizes = {'h': 78, 'c': 66, 'b': 44, 'i': 42, 's': 38}
    image = Image.new('RGB', (wide + 200, sum(int(sizes[k] * 1.45) for k, _, _ in rows) + 220), '#d8d4cc')
    d = ImageDraw.Draw(image)
    d.rectangle((60, 60, wide + 140, image.height - 60), 'white', 'black', 5)
    y = 90
    for kind, left, right in rows:
        size = sizes[kind]
        font = ImageFont.load_default(size)
        bold = 1 if kind in 'hcb' else 0
        d.text((90 + (50 if kind == 'i' else 0), y), left, 'black', font, stroke_width=bold)
        d.text((wide + 110, y), right, 'black', font, anchor='ra', stroke_width=bold)
        y += int(size * 1.45)
        d.line((90, y - 6, wide + 110, y - 6), 'black', 2)
    image.rotate(angle, expand=True, fillcolor='#d8d4cc', resample=Image.BICUBIC).save(path)


if __name__ == '__main__':
    draw(CANADIAN, 'canadian.png')
    draw(AMERICAN, 'american.png')
