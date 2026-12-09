"""Gera todos os ícones do Zeus a partir de art/zeus-source.png (quadrado, fundo até a borda).

Uso: python art/make_icons.py [caminho/da/arte.png]
Saídas:
  art/zeus.png, art/zeus.ico                         (instalador / Linux)
  desktop/src/main/resources/zeus.png                (janela e bandeja)
  android/src/main/res/mipmap-*/ic_launcher_bg.png   (camada do ícone adaptativo)
  android/src/main/res/drawable-nodpi/zeus_logo.png  (logo no cabeçalho do app)
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

ROOT = Path(__file__).resolve().parent.parent
ART = ROOT / "art"
RES = ROOT / "android" / "src" / "main" / "res"
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def square(img: Image.Image) -> Image.Image:
    w, h = img.size
    s = min(w, h)
    return img.crop(((w - s) // 2, (h - s) // 2, (w - s) // 2 + s, (h - s) // 2 + s))


def rounded(img: Image.Image, radius_ratio: float) -> Image.Image:
    size = img.size[0]
    mask = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size * 4 - 1, size * 4 - 1), radius=int(size * 4 * radius_ratio), fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    out = img.copy()
    out.putalpha(mask)
    return out


def main() -> None:
    src_path = Path(sys.argv[1]) if len(sys.argv) > 1 else ART / "zeus-source.png"
    src = square(Image.open(src_path).convert("RGBA"))
    if src_path.resolve() != (ART / "zeus-source.png").resolve():
        src.save(ART / "zeus-source.png")

    # Desktop: cantos arredondados, estilo ícone de app.
    desk = rounded(src.resize((1024, 1024), Image.LANCZOS), 0.22)
    desk.resize((512, 512), Image.LANCZOS).save(ART / "zeus.png")
    res_dir = ROOT / "desktop" / "src" / "main" / "resources"
    res_dir.mkdir(parents=True, exist_ok=True)
    desk.resize((256, 256), Image.LANCZOS).save(res_dir / "zeus.png")
    desk.save(ART / "zeus.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])

    # Android: camada de 108dp. O lançador mostra só os 72dp do centro, então a arte
    # entra reduzida a 74% (cabe na máscara redonda) sobre a própria arte ampliada e desfocada (o gradiente continua até a borda).
    big = src.resize((1024, 1024), Image.LANCZOS).filter(ImageFilter.GaussianBlur(60))
    inner = src.resize((758, 758), Image.LANCZOS)
    big.paste(inner, ((1024 - 758) // 2, (1024 - 758) // 2))
    for name, scale in DENSITIES.items():
        d = RES / f"mipmap-{name}"
        d.mkdir(parents=True, exist_ok=True)
        big.resize((round(108 * scale), round(108 * scale)), Image.LANCZOS).save(d / "ic_launcher_bg.png")

    # Android: logo arredondado para o cabeçalho do app.
    logo_dir = RES / "drawable-nodpi"
    logo_dir.mkdir(parents=True, exist_ok=True)
    desk.resize((192, 192), Image.LANCZOS).save(logo_dir / "zeus_logo.png")
    print("Ícones gerados a partir de", src_path)


if __name__ == "__main__":
    main()
