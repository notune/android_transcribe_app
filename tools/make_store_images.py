#!/usr/bin/env python3
"""Makes the images for the app stores in fastlane/metadata/android.

    make_store_images.py [folder with raw screenshots] [folder with Roboto]

Without arguments only the icon and the feature graphic are made. The raw
screenshots are <language>/<1-6>.png, taken on a phone with 1080x2400 pixels.
Needs rsvg-convert.
"""
import os
import pathlib
import subprocess
import sys
import tempfile
from xml.sax.saxutils import escape

from make_icon import ART, BACKGROUND, LIGHT, ROOT, WHITE, cursor, rounded

STORE = ROOT / "fastlane/metadata/android"
DARK = "#005048"
LANGUAGES = ["en-US", "de-DE", "es-ES", "fr-FR", "it-IT", "pt-BR", "ru-RU"]

# Line breaks are chosen by hand so that no line gets too long.
CAPTIONS = {
    "en-US": ["Speak instead\nof typing", "A keyboard\nfor your voice", "Subtitles for\nwhatever plays",
              "Recordings\nbecome text", "Add models for\nmore languages", "No internet.\nNo account."],
    "de-DE": ["Sprechen\nstatt tippen", "Eine Tastatur\nfür deine Stimme", "Untertitel für\nalles, was läuft",
              "Aufnahmen\nwerden zu Text", "Modelle für\nweitere Sprachen", "Kein Internet.\nKein Konto."],
    "es-ES": ["Habla en lugar\nde escribir", "Un teclado\npara tu voz", "Subtítulos para\ntodo lo que suena",
              "Las grabaciones\nse vuelven texto", "Modelos para\nmás idiomas", "Sin internet.\nSin cuenta."],
    "fr-FR": ["Parlez au lieu\nde taper", "Un clavier\npour votre voix", "Des sous-titres\npour tous les sons",
              "Vos enregistrements\nen texte", "Des modèles pour\nd’autres langues", "Sans Internet.\nSans compte."],
    "it-IT": ["Parla invece\ndi scrivere", "Una tastiera\nper la tua voce", "Sottotitoli per\ntutto ciò che suona",
              "Le registrazioni\ndiventano testo", "Modelli per\naltre lingue", "Niente internet.\nNiente account."],
    "pt-BR": ["Fale em vez\nde digitar", "Um teclado\npara a sua voz", "Legendas para\ntudo o que toca",
              "Gravações\nviram texto", "Modelos para\nmais idiomas", "Sem internet.\nSem conta."],
    "ru-RU": ["Говорите,\nа не печатайте", "Клавиатура\nдля голоса", "Субтитры\nдля любого звука",
              "Записи\nстановятся текстом", "Модели для\nдругих языков", "Без интернета.\nБез аккаунта."],
}


def render(svg, target, width, height, env=None):
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile("w", suffix=".svg", dir=ART) as file:
        file.write(svg)
        file.flush()
        # Google Play accepts no transparency.
        subprocess.run(["rsvg-convert", "-w", str(width), "-h", str(height), "-b", BACKGROUND, "-o", target, file.name], check=True, env=env)


def feature_graphic():
    """A voice on the left becomes written words on the right. Needs no translation."""
    heights = [36, 70, 118, 84, 150, 214, 128, 176, 250, 190, 112, 158, 84, 48]
    voice = "".join(rounded(86 + i * 30 - 7, 250 - h / 2, 14, h, 6.999) for i, h in enumerate(heights))
    words, x = "", 0
    for y, widths in [(172, [84, 126, 62]), (250, [138, 54, 80]), (328, [66, 122])]:
        x = 594
        for w in widths:
            words += rounded(x, y - 15, w, 30, 14.999)
            x += w + 18
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 500"><rect width="1024" height="500" fill="{BACKGROUND}"/>'
            f'<rect x="548" y="96" width="400" height="308" rx="36" fill="{DARK}"/>'
            f'<path fill="{LIGHT}" d="{voice}"/><path fill="{WHITE}" d="{words}"/>'
            f'<path fill="{LIGHT}" d="{cursor(x + 16, 328, 1.5)}"/></svg>')


def screenshot(image, caption):
    lines = caption.split("\n")
    texts = "".join(f'<text x="540" y="{150 + i * 100}" text-anchor="middle">{escape(line)}</text>' for i, line in enumerate(lines))
    width, top = 693, 330  # the whole phone fits: the buttons are at the bottom
    height = width * 2400 / 1080
    return (f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 1080 1920">'
            f'<rect width="1080" height="1920" fill="{BACKGROUND}"/>'
            f'<g font-family="Roboto" font-weight="700" font-size="84" fill="{WHITE}">{texts}</g>'
            f'<clipPath id="phone"><rect x="{540 - width / 2}" y="{top}" width="{width}" height="{height}" rx="56"/></clipPath>'
            f'<rect x="{540 - width / 2 - 14}" y="{top - 14}" width="{width + 28}" height="{height + 28}" rx="70" fill="{DARK}"/>'
            f'<image clip-path="url(#phone)" x="{540 - width / 2}" y="{top}" width="{width}" height="{height}" xlink:href="{image.name}"/></svg>')


def main():
    icon = (ART / "icon.svg").read_text()
    (ART / "feature.svg").write_text(feature_graphic() + "\n")
    for language in LANGUAGES:
        images = STORE / language / "images"
        render(icon, images / "icon.png", 512, 512)
        render(feature_graphic(), images / "featureGraphic.png", 1024, 500)
    if len(sys.argv) < 3:
        return
    raw, fonts = pathlib.Path(sys.argv[1]).resolve(), pathlib.Path(sys.argv[2]).resolve()
    with tempfile.TemporaryDirectory() as folder:
        config = pathlib.Path(folder, "fonts.conf")
        config.write_text(f"<fontconfig><dir>{fonts}</dir><cachedir>{folder}</cachedir></fontconfig>")
        env = {**os.environ, "FONTCONFIG_FILE": str(config)}
        for language in LANGUAGES:
            for i, caption in enumerate(CAPTIONS[language], 1):
                source = raw / language / f"{i}.png"
                with tempfile.NamedTemporaryFile(suffix=".png", dir=ART) as copy:  # rsvg only opens files next to the SVG
                    copy.write(source.read_bytes())
                    copy.flush()
                    render(screenshot(pathlib.Path(copy.name), caption), STORE / language / "images/phoneScreenshots" / f"{i}.png", 1080, 1920, env)  # Google Play recommends 9:16


if __name__ == "__main__":
    main()
