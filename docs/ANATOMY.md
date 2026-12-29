# The Body Figure

The body on the Muscle Map, in the workout log and next to every routine is a flat drawing made for FitDash. It isn't traced or copied from another app or an atlas, so there's no license to keep to and nothing to credit.

It's all in one file, [`Figure.kt`](../app/src/main/java/com/example/fitdash/Figure.kt). There are no images.

## How It's Written Down

Every line of the text at the top is one shape:

```
F|CHEST|120,98* 106,95.5 94,93.5 86,94.5* 79.5,106 76,120* 78,133 87,144 101,149 112,147.5 120,142*
```

- `F` is the front, `K` the back, and `B` both.
- Then comes the muscle. `~` is a fine line inside one, and any other name is a part that isn't trained, such as a hand or a knee.
- The points are on a grid of 240 by 460, on the left half of the body. The right half is the mirror image. A name that starts with `=` is whole already.
- A curve runs through the points. A star makes a point a corner.

Shapes that touch share their points, so there's a single line between them.

## Colors and Touch

| | |
|---|---|
| Gray | No sets |
| Soft blue | Under the target |
| Teal | On target |
| Coral | Over the target |

Each state also has a sign and a word, so it doesn't take color to tell them apart.

A touch is turned back into a place on the grid and checked against the same curves that are drawn. That works the same at any size. Some muscles are thinner than a finger, so a touch that lands just beside one still counts.

The head has no face, ears or hair on purpose.
