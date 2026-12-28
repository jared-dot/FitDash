# The body on the Muscle Map

The muscles are real anatomy, not a drawing. They come from **BodyParts3D**, a set of 3D models of the human body made for research and teaching.

> BodyParts3D, © The Database Center for Life Science licensed under CC Attribution 4.0 International

- Source: [BodyParts3D at the Life Science Database Archive](https://dbarchive.biosciencedbc.jp/en/bodyparts3d/desc.html), release 3.0, taken as STL files from [this copy](https://github.com/Kevin-Mattheus-Moerman/BodyParts3D)
- License: [CC BY 4.0](https://dbarchive.biosciencedbc.jp/en/bodyparts3d/lic.html), last updated by the archive on 2025-02-27. Older copies still mention CC BY-SA 2.1 Japan, which it replaced
- The four pictures made from it, `app/src/main/res/drawable-nodpi/body_*.webp`, may be used under the same CC BY 4.0, with the credit above

No artwork from another app or website was used.

## What was changed

- 438 muscles, tendons and bones were put into the 18 groups FitDash counts sets for. Everything else is gray
- They were drawn from the front and from behind, with light and shadow of their own
- The sheet of tendon over the abdominals and the lower back was left out, so the muscles under it show
- The head is a plain oval without a face. Hands and feet have skin, because their small muscles aren't trained one by one

## How it works in the app

Each side is two pictures of the same size. One is only light and shadow. The other says what every pixel belongs to. `Anatomy.kt` puts the week's colors on when the page opens, so one body fits all four looks and every palette, and a tap is answered by the same map that colored the muscle. Nothing has to be lined up by hand, whatever size the body is drawn in.

What the groups mean on the body: *Traps* is the upper part of the trapezius, and *Upper Back* is its middle and lower part with the rhomboids, infraspinatus and teres. That's how exercises were already counted: shrugs for one, rows for the other.

## Making them again

```bash
git clone https://github.com/Kevin-Mattheus-Moerman/BodyParts3D
gcc -O3 -march=native -ffast-math -shared -fPIC -o tools/anatomy/raster.so tools/anatomy/raster.c -lm
python3 tools/anatomy/make.py BodyParts3D app/src/main/res/drawable-nodpi
```

It needs Python with NumPy and OpenCV, about 8 GB of memory, and a minute.
