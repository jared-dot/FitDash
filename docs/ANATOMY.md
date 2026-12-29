# The Body Figure

The body on the Muscle Map, in the workout log and next to every routine is a flat drawing made for FitDash. It isn't traced or copied from another app or an atlas, so there's no license to keep to and nothing to credit.

It's all in one file, [`Figure.kt`](../app/src/main/java/com/example/fitdash/Figure.kt). There are no images.

## How It's Written Down

Every line of the text at the top is one shape:

```
F|CHEST|120,99* 117.5,91.5 108,88.5 92,86.5* 82,97 76,111* 77.5,124 87,133.5 102,136 114.5,133.5 120,125*
```

- `F` is the front, `K` the back, and `B` both.
- Then comes the muscle. Any other name is a part that isn't trained, such as a hand or a knee.
- `FRONT_DELTS+SIDE_DELTS` is one plate for two muscles. The shoulders have a single cap on each side, so the drawing stays clean. The cap takes the color of the one that got more sets, and both can be looked at below the map.
- The points are on a grid of 240 by 460, on the left half of the body. The right half is the mirror image. A name that starts with `=` is whole already.
- A curve runs through the points. A star makes a point a corner.

The shapes are drawn from the top of the list down, so a later one lies over its neighbors and there's a single line between them. There are no lines inside a plate, and none on the hands and feet.

## Colors and Touch

| | |
|---|---|
| Gray | No sets |
| Blue, only tinted, with a bright line | Under the target |
| Green | On target |
| Coral | Over the target |

Each state also has a sign and a word, so it doesn't take color to tell them apart.

A touch is turned back into a place on the grid and checked against the same curves that are drawn. That works the same at any size. A touch that lands beside a plate, or anywhere in the box around it, goes to the closest one. Tapping the same plate again lets it go.

The head has no face or hair on purpose.
