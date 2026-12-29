# The Body Figure

The body on the Muscle Map, in the workout log and next to every routine is a flat drawing with a front and a back. It's traced from a reference picture that was generated for FitDash. Nothing in it comes from another app or an atlas.

It's all in one file, [`Figure.kt`](../app/src/main/java/com/example/fitdash/Figure.kt). There are no images.

## How It's Written Down

There are two lists for each side, on a grid of 240 by 470. Only the left half is written down. The right half is its mirror image, so both are exactly alike.

**Edges** are the lines of the drawing. Each is a point, and then for every curve its two handles and the point it leads to:

```
82.6,91.2 85.1,91.9 88.6,92.3 91.3,92.4
```

**Shapes** put the edges together, by their number:

```
CHEST 12 -7 15 -3
```

- A minus means the edge runs backwards.
- An edge between two muscles is written once and used by both. So there's one line between them, and never a gap or an overlap.
- `=` is half of a shape that crosses the middle, such as the trapezius on the back.
- `FRONT_DELTS+SIDE_DELTS` is one plate for two muscles, because each shoulder has a single cap. It takes the color of the one that got more sets, and both can be looked at below the map.
- `BODY` is the whole silhouette, and `LIMB` a part that's gray without being a muscle, such as a hand.

Lines inside a muscle, such as the ones in the thigh, are edges that no two different shapes meet at. They're drawn, and the muscle still lights up as a whole.

## Colors and Touch

| | |
|---|---|
| Gray | No sets |
| Blue, only tinted, with a bright line | Under the target |
| Green | On target |
| Coral | Over the target |

Each state also has a sign and a word, so it doesn't take color to tell them apart.

A touch is turned back into a place on the grid and checked against the same curves that are drawn, so what lights up is exactly what was touched. On a line, or in a gap that's thinner than a finger, the closest muscle counts. Tapping the same muscle again lets it go.
