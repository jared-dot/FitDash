package com.example.fitdash

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

/*
 * The body on the Muscle Map, on the routines and in the workout log: a front and a back, traced from FitDash's own reference picture. The left half of each is written
 * down, and the right half is its mirror image, so both sides are exactly alike. A line between two muscles is written once and used by both, so there's never a gap or an
 * overlap between them, and a touch is answered by the same curves that are drawn. See docs/ANATOMY.md.
 */

/*
 * EDGES has one line of the drawing on each row: a point, and then for every curve its two handles and the point it leads to.
 * SHAPES puts closed shapes together from those rows, counted from 1. One with a minus runs backwards. = is half of a shape that crosses the middle. BODY is the whole
 * silhouette, LIMB is what's gray without being a muscle, and a plate for two muscles has both names.
 */
private const val FRONT_EDGES = """
    120,26.4 118.2,26.3 116.4,26.1 114.6,25.8 112.5,25.3 109.8,23.9 107.6,24.4 106.5,24.6 105.7,25.4 105.1,26.3 101.8,30.7 104.5,36.8 101.9,41.1 101.4,41.1 101,41 100.5,40.8
    53.6,128.8 53.9,124.9 52.9,121.1 53.2,117.2 53.7,107.8 58.6,97.1 67.5,92.9 70.8,91.2 74.4,90.8 78,90.1
    53.6,128.8 54.4,129.6 54.8,130.7 55.6,131.5 56.8,131.2 57.7,130.4 59,130.1
    53.6,128.8 52.4,130.1 51.9,131.9 51.3,133.5 48.1,142.1 47.3,151.1 47.2,160.1
    120,9.9 117.5,9.7 109.7,10.3 107.9,12.2 107.3,12.8 107.5,13.8 106.8,14.5 106.4,15 105.6,15.3 105.1,15.7 104.1,16.5 103.2,17.3 102.4,18.3 97,24.8 99.9,33.2 100.5,40.8
    65.6,169.9 67.7,166.6 69.5,163.3 70.9,159.7 71.9,157.1 72.9,151.8 74.5,149.9
    65.6,169.9 65.9,172.4 65.3,175.1 65.3,177.6 65.1,183.1 65,188.5 63.8,193.8 62.2,201.1 58.7,207.8 56.4,214.9 55.6,217.4 54.4,224 53,225.6
    65.6,169.9 62.8,171 60.9,174.6 57.5,172.9 56,172.2 55.1,170.7 53.6,170
    120,71.8 115.2,71.6 111.6,69.2 108.3,65.8 107.4,64.8 106.6,63.7 105.4,63
    53.6,170 53.2,169.1 52.8,168.1 52.5,167.1
    53.6,170 53.4,172.6 54.6,175.1 55.2,177.6 56,181.2 56.5,184.9 56.5,188.6 56.4,199.1 52.5,209.1 52.1,219.5 52.1,221.5 51.7,224 53,225.6
    120,179.9 118.6,178.1 119.4,175.2 117.5,173.7 116.7,173.1 115.5,172.9 114.6,172.4
    101.9,158 101.3,159 100.4,159.9 99.9,160.9 99.1,163.1 99.2,169.4 100.7,171.3 101.3,172 102.4,172.4 103.1,173
    101.9,158 99.2,156.6 98.7,155.6 98.4,152.5 98.2,150.3 98.1,148 99.3,146.2 100,145 101.1,144.2 102.3,143.5 104.9,142 114.6,138.8 117.2,140.2 118.5,140.9 118.6,142.5 118.8,143.8 119,146 119.3,150.6 117.6,152.2 116.8,153 115.7,153.2 114.9,154
    101.9,158 106.2,156.4 110.3,154.8 114.9,154
    120,196.4 118.8,194.9 119,192.8 117.8,191.5 116.9,190.6 115.7,190.4 114.8,189.6
    81.4,208 81.6,206 82.2,203.8 83.1,202
    81.4,208 78.7,213.8 79.1,220.2 77.9,226.3 77,231.5 71.9,250 73.1,253.9
    81.4,208 83.8,209 86.7,210.6 88.1,212.9
    94.2,218.2 93.2,216.1 90.5,213.6 88.1,212.9
    94.2,218.2 93.7,221.7 95.1,226.2 95.9,229.6 98.9,244.2 104,258.2 107.1,272.8 107.8,276.3 108.4,279.8 108.9,283.4 109.2,286 109.2,291.8 110.5,293.8
    94.2,218.2 98.6,219.9 106.5,232.8 108.3,237.2 109.9,241.3 110.5,246.3 113.4,249.7 114.9,251.5 116.8,252.1 118.9,253.1
    40,231.2 39.3,228.8 40,226 40.1,223.5 40.2,221.2 40.2,219 40.1,216.8 39.7,198.7 37.8,184.9 44.3,167.4 45.2,165 45.9,162.3 47.2,160.1
    40,231.2 39.9,232.7 40.3,234 40.4,235.4 40.6,237 40.7,238.6 40.6,240.1 40.5,244 39.8,248.9 40.2,252.7 40.4,255 43.9,263.8 45.3,265.6 46.7,267.3 48.8,268.5 50.6,269.7 51.7,270.5 54.4,272.7 55.8,272.5 56.6,272.3 57.1,271.8 57.3,271.1 58.5,267.2 54,265.2 52.4,262.5 50.8,259.9 49.6,251.8 52.9,250.1 53.3,250.3 53.5,250.5 53.8,250.9 55.3,253.3 55.4,259 59.1,259.5 62.4,259.9 61.3,256.4 60.8,254.5 60.4,252.7 59.8,251 59.5,249.1 59.1,246.4 59.2,243.6 58.3,240.9 57.4,238.4 55.4,236.6 54.1,234.2 53.5,232.9 53.2,231.5 52.8,230.1
    40,231.2 41.3,231.3 42.7,231.7 44,231.7 46.9,231.7 49.9,230.7 52.8,230.1
    80.9,242.5 82.1,238.7 84,235.4 85.5,231.8 86.2,230 86.6,227.9 87.4,226.2 87.7,225.6 88,225.3 88.4,224.9
    80.9,242.5 81.6,245.1 80,251.4 79.6,254.4 79.3,257 79.1,259.6 78.9,262.3 78.1,274.7 79,287.1 81.5,299.3 82.1,302.5 82.7,305.8 83.8,309
    80.9,242.5 77.1,244.7 76.5,251.7 73.1,253.9
    110.5,293.8 110.2,297.2 109.3,300.4 108.5,303.8 108.2,305.5 108.1,307.4 107.4,309 107.1,309.6 106.8,309.9 106.4,310.4
    110.5,293.8 112.2,292.1 112.5,289.2 113.1,287 115.3,279.1 116.8,271 117.9,262.9 118.3,259.6 118.5,256.4 118.9,253.1
    89.1,310 90.1,307.2 90.6,304.3 91.5,301.5 93.1,296.2 95,291.1 96.4,285.7 97,283.2 97.9,276.1 99,274.5
    89.1,310 89.5,312.8 89,315.6 89.2,318.4 89.6,322.6 92.6,332.7 98.7,329.5 101.4,328 102,324.8 104.4,323.1
    89.1,310 86.1,310.6 86.3,309.8 83.8,309
    74,341.2 74,337.2 74.7,333.2 75,329.1 75.1,327.3 75.2,325.5 75.2,323.7 75.2,322.2 75,320.6 75.5,319.1
    74,341.2 72.5,344.2 71.8,347.7 70.9,350.9 69.3,356.7 67.9,362.5 67.6,368.6 66.9,381.2 69.6,393.8 70.9,406.3 71.4,410.4 71.8,414.5 71.8,418.5 71.8,420.4 71.6,422.2 71.8,424
    74,341.2 76,342.5 76.8,345.3 77.6,347.4 82.2,360.3 81.8,373.7 81.4,387.1 81.2,393.3 81.1,399.6 81.3,405.7 81.3,409.2 81.4,412.7 81.7,416.2 81.9,418.5 82.3,420.9 82.2,423.2
    82,164.6 84,162.5 82.2,159.3 82.6,156.7 83.7,156.6 84.3,156.9 85.4,156.7 85.5,156.1 85.6,156.8 85.6,156.1 85.7,154.7 84.4,152.9 84.3,151.2 85.5,150.8 86.3,151.1 87.5,150.5 87.5,149.4 87.7,151.1 87.6,149.9 87.5,148.3 85.9,147.4 86.1,145.4 88,144.6 89.4,144.4 90.8,142.8
    82,164.6 82,166.3 82.5,167.9 82.9,169.5 83.4,171.9 83.7,174.4 83.7,176.9 83.8,182.4 82.4,187.8 82.1,193.3 82,196.2 82.6,199.1 83.1,202
    82,164.6 80,162.6 77.8,156.7 76.6,153.9 76,152.5 75.6,151 74.5,149.9
    71.8,424 71,426.5 71,429.1 70.3,431.5 69.3,434.7 65.4,440.7 63.4,443.4 60.8,446.7 55.7,448.6 54.5,452.8 53.5,456 55.2,459 58,460.5 60,461.5 62.2,461.6 64.3,461.9 69.6,462.4 70.4,462.5 74.6,459.2 75.8,458.3 77.1,457.5 78,456.3 79.3,454.6 79.8,452.5 81.3,450.9 83.2,448.7 86.4,448 87.4,445 87.7,444.3 87.8,443.4 87.8,442.6 87.9,440 86.9,437.5 86.9,434.9 86.9,431.9 87.9,429.3 87.5,426.4
    71.8,424 73.5,423.8 75.1,423.2 76.8,423 78.6,422.9 80.4,423.2 82.2,423.2
    99,274.5 98.5,269.5 96.9,264.7 95.6,259.9 93.8,253.3 92.2,246.8 91.1,240.1 90.5,237 89.7,226.9 88.4,224.9
    99,274.5 99.4,274.9 99.7,275.2 100,275.7 100.9,277.4 101.1,279.5 101.6,281.3 103.1,287.5 104.3,293.7 105,300 105.3,302.7 105.1,308.3 106.4,310.4
    120,253 119.6,253 119.3,253 118.9,253.1
    82.6,91.2 83.8,92.8 86,93.3 86.3,95.4 86.4,96.5 86,97.5 86.1,98.5
    82.6,91.2 81,91 79.4,90.9 78,90.1
    82.6,91.2 86.1,90 91.2,92.6 95,92.1
    103.1,173 102.4,173.7 101.4,174.3 100.9,175.3 99.8,177.7 100.3,185.3 101.9,187.5 102.5,188.3 103.5,188.8 104.2,189.4
    103.1,173 107,172.9 110.8,172.6 114.6,172.4
    104.4,323.1 105.6,319 106.2,314.7 106.4,310.4
    104.4,323.1 106.4,327.8 98.4,344.1 97.1,349.8
    114.8,189.6 115.7,189 117.1,188.7 117.9,187.9 119.2,186.7 118.9,184.8 120,183.5
    114.8,189.6 111.2,189.6 107.8,189.4 104.2,189.4
    52.5,167.1 53.1,164.8 52.4,162.1 52.4,159.7 52.2,152.8 53.4,145.7 55.7,139.1 56.7,136.2 58.7,133.1 59,130.1
    52.5,167.1 49.9,165.5 50,161.7 47.2,160.1
    105.4,63 105.2,62.1 103.3,55.8 103.1,55.5 102.5,54.5 101,54.2 100.2,53.1 98.5,50.9 97,44.3 98.8,41.9 99.2,41.3 99.9,41 100.5,40.8
    105.4,63 104.4,66.7 105.4,70.7 104.2,74.8
    74.5,149.9 74.3,145.8 75.5,141.6 75.8,137.5 76,134.8 75.6,131.8 76.4,129.1
    114.6,172.4 115.7,171.4 117.4,171.2 118.2,169.9 119.4,168 119.4,157.8 118.1,155.9 117.4,154.8 115.9,154.7 114.9,154
    87.5,426.4 87.6,424.6 87.3,423 87.3,421.2 87.2,418.7 87.3,416.2 87.4,413.8
    87.5,426.4 85.6,425.9 83.7,424.6 82.2,423.2
    104.2,74.8 102.1,76 100.4,77.8 98.1,79.1 93.3,81.6 80.8,86 78,90.1
    104.2,74.8 104.8,76 104.7,77.2 104.6,78.6 103.8,86.4 97.4,86.2 95,92.1
    83.1,202 86.2,203.1 89.1,205.4 91.8,207.2 93,208 94.3,209.3 95.7,209.6 96.3,209.8 96.8,209.9 97.3,209.7 99.4,208.6 98.2,199.3 98.1,197 97.5,188.4 96.4,179.9 96.1,171.2 96.1,169.1 96.1,167 96.2,164.9 96.3,163 96.6,161.2 96.5,159.3 96.3,156.7 95.4,154.1 95.3,151.5 95.2,149.9 95.9,148 95.3,146.5 94.8,144.9 92.2,143.4 90.8,142.8
    53,225.6 53,227.1 53.1,228.6 52.8,230.1
    88.4,224.9 88.5,223.1 88.5,221.4 88.4,219.7 88.3,217.4 87.7,215.1 88.1,212.9
    97.1,349.8 97.8,352.7 97.7,356 98,359 98.4,363.9 99.1,368.9 98.8,373.8 98.6,376 98.3,378.1 97.7,380.2 96.7,383.8 95.1,387.2 93.9,390.6 92.5,394.6 91.4,398.8 90.4,402.9 89.8,405.6 88.9,411.9 87.4,413.8
    97.1,349.8 93.5,351.6 90.3,360.6 89.4,364.5 88.2,369.1 87.9,373.9 87.4,378.7 86.7,387 86.2,395.4 86.4,403.8 86.4,406.6 85.8,411.4 87.4,413.8
    95,92.1 96.1,92.7 97.3,92.8 98.2,93.6
    98.2,93.6 97.1,94.6 95.8,94.6 94.4,95 93.3,95.3 92.3,95.6 91.3,96.1 89.6,96.8 88,98.3 86.1,98.5
    98.2,93.6 102.7,93.6 112.4,94.4 115.6,97.6 118.6,100.6 118.2,108.1 118.4,112.1 118.7,118 119.2,130 114.7,134.4 112.3,136.7 108.8,137.5 105.7,138.2 102.2,139 98.4,139.7 94.8,139.6 92.7,139.5 90.6,139 88.5,138.9
    120,227.8 109.4,230.8 104.5,211.5 102.9,204.3 102.2,201.1 100.9,195.1 101.9,192.1 102.4,190.8 103.3,190.3 104.2,189.4
    73.1,253.9 71.7,259.5 71.2,265.2 70.8,271.1 69.8,287.3 71.4,303.4 75.5,319.1
    86.1,98.5 82,103.6 79,109.6 75.1,114.9 74,116.4 72.7,118 71.3,119.3 70,120.7 68.3,121.7 67.4,123.5
    75.5,319.1 76.9,320.1 77.4,322.5 79,323.1 80.1,323.5 80.9,323 81.6,322.1 84.6,318.4 83.1,313.1 83.8,309
    88.5,138.9 88.9,140.5 89.9,141.4 90.8,142.8
    88.5,138.9 86.6,137.7 84.6,136.7 82.8,135.2 80.9,133.5 78.5,130.1 76.4,129.1
    59,130.1 61.4,127.4 64.3,125.3 67.4,123.5
    76.4,129.1 75.3,126.7 73.8,124.2 70.9,123.7 69.7,123.6 68.6,123.7 67.4,123.5
    83.6,329.5 76.4,330.7 79,345.9 85.8,345.2 91.7,344.7 95.5,333.7 88.5,330.3 87,329.6 85.2,329.2 83.6,329.5
    81.1,142.5 82.2,144.4 84.2,145.6 86.3,145.2
    81,148.6 81.6,150 82.9,151.2 84.5,151.2
"""
private const val FRONT_SHAPES = """
    =BODY 5 -56 57 62 -2 4 -23 24 -65 -7 6 -39 38 -17 18 73 -34 35 40 60 -67 -51 50 -29 30 -44
    TRAPS 46 -62 63 -47
    OBLIQUES 38 64 -76 77 -58 -39
    ABS 14 -15
    ABS 13 49 59 -15
    ABS 12 -49 48 -53 52
    ABS 16 53 -72
    CHEST 45 74 -79 -77 -71 -69 -47
    QUADS 18 73 75 -33 32 50 -29 -21 20 -19
    ADDUCTORS 21 30 -22
    CALVES 35 41 -36
    CALVES 67 -68
    FOREARMS 7 65 -25 23 -55 -10 -8
    BICEPS 3 78 -79 -58 -6 8 10 55 -4
    FRONT_DELTS+SIDE_DELTS 2 -46 45 74 -78 -3
    LIMB 24 -25
    LIMB 40 61 -41
    LIMB 80
"""

private const val BACK_EDGES = """
    116.8,150.6 116.6,149.9 116.4,149.3 116.1,148.6 115.3,146.7 114,144.9 113,143.1 111.3,140.3 109.8,136.3 107.5,134
    116.8,150.6 116,152.5 116,154.6 115.6,156.6 115.1,159.1 114.3,161.6 113.3,164.1 110.3,171.4 105.4,177.7 102.3,184.9 101.7,186.5 101.1,188 100.6,189.6 100.1,191.3 100,193.2 98.9,194.6
    116.8,150.6 118.1,151.4 118.7,152.8 120,153.5
    97,348.6 97.2,352.3 97.4,355.9 97.9,359.5 98.4,364.1 99.2,368.8 99.2,373.5 99.2,380.4 97.4,388 94,394
    97,348.6 95.8,347.3 95.6,345.6 94.7,344.1 94,342.9 93.1,341.7 91.6,341.7 87.7,341.7 87.4,347.1 84.9,348.7 82.7,346.3 83.2,338.3 78.2,338.9 76.7,339 75.5,340.3 74.1,340.8
    97,348.6 98.6,346.9 99.5,343.1 99.5,340.9
    94,394 92.5,394.5 91.4,396 89.9,396.2 85.1,396.7 85.1,387.2 83,384.8 81.1,385.8 79.3,390.7 77.4,392.6 72.6,397.5 71.6,391.3 68.6,389.2
    94,394 94.2,396.9 92.3,401.2 91.5,404 90.2,409 88.8,414.1 87.9,419.2 87.2,423.2 86.6,427.3 86.6,431.4 86.7,433.9 87.4,436.4 87.3,438.9 87.3,440.9 86.3,442.8 86.2,444.8 85.9,449.2 88.2,453.9 86.6,458.2 85.8,460.3 84,461.3 81.9,461.8 79.4,462.3 76.7,462.4 74.2,461.8 71.4,461.1 69.6,459.2 67.1,458 64.1,456.6 55.9,455.8 54.8,452 54.4,450.8 54.8,449.7 55.6,448.9 56.7,447.8 58.4,447.6 59.7,446.9 62.8,445.3 65.5,443 68,440.7 68.5,440.2 69.3,439.8 69.6,439.2 70.4,438 70.7,435 71,433.5 71.8,429.5 71.6,425.6 71.4,421.6 71.1,415.3 70.4,409 69.6,402.7 69.2,399.4 67.8,392.2 68.6,389.2
    82,228.5 81.1,232.8 80.3,237 81.2,241.4 83.8,253.6 96.7,258.3 107.9,255.4 110.5,254.7 113.1,253.5 115.3,251.9 116.9,250.7 118,249.4 120,248.8
    82,228.5 80.6,228.5 79.2,228.5 77.8,228.5
    82,228.5 85.1,218.2 84.5,208.5 96.4,203.9 97.8,203.4 99.2,203 100.6,202.9 102.2,202.7 103.8,202.9 105.2,202.1
    104.6,57.2 103.6,54.8 103.4,55.6 101.6,54.3 100.2,53.3 99.5,51.6 99.1,50 98.4,47.7 97.7,44.6 98.8,42.4 99.2,41.4 100,41 100.2,39.8 100.3,38.3 99.7,36.4 99.5,34.9 99.2,32.6 99,30.2 99.2,27.8 99.4,24.6 100.3,20.5 102.8,18.3 103.6,17.4 104.8,17.1 105.6,16.3 106.6,15.4 107.2,14.4 108.2,13.6 111.4,11.1 116,10.1 120,10
    104.6,57.2 104.1,60.1 105,63.2 105,66.1 105,68.8 104.1,71.8 104.6,74.5
    104.6,57.2 107.9,59.3 106.7,62.8 111.6,62.6
    54,129.2 50.9,115.4 55.7,97 70.5,92 72.6,91.3 74.7,90.8 76.9,90.8
    54,129.2 51.1,134.2 49.2,140.1 48.4,145.8 47.9,149.4 47.8,153.1 47.4,156.8 47.2,159.3 46.4,161.7 46.2,164.2
    54,129.2 55.7,128.7 57,127.5 58.5,126.6 61.1,124.9 67.5,121.3 70.5,121
    76.9,90.8 78.3,89.1 80.3,88.1 82.1,87 84.9,85.4 87.6,84 90.5,82.6 94.7,80.7 102,78.3 104.6,74.5
    76.9,90.8 78.2,91.8 79.8,92.3 81.3,93 84.5,94.5 89.2,96.6 91.2,99.5
    83.2,202 82,205.6 80.7,209.2 79.9,212.9 78.9,218.1 78.5,223.3 77.8,228.5
    83.2,202 80.9,195.1 83.6,187.4 83.9,180.4 83.9,178.3 83.9,176.2 83.7,174.2 83.6,172.4 83.2,170.9 83.5,169.1
    83.2,202 85.6,201.5 87.7,200 90,199.4 93,198.6 95.9,199 98.9,198.8
    77.8,228.5 72.4,250.2 69.5,272.7 71.4,295 72,302.7 73.7,310.3 74.6,318 74.9,320.3 75,322.7 75,325.1 75,326.5 74.7,328 74.9,329.3 75,329.9 75.2,330.3 75.5,330.8
    111.6,62.6 113.8,60.4 116.9,59.7 120,59.5
    111.6,62.6 112,66.4 108.5,73.3 104.6,74.5
    46.2,164.2 44.8,166 44.3,168.4 43.5,170.5 38.1,185.9 40,202.1 40.4,218 40.4,219.9 40.4,221.7 40.3,223.6 40.2,226.1 39.5,228.8 40.2,231.2
    46.2,164.2 49,167 48.2,171.4 49.6,174.7 50.6,176.9 52.9,178.1 55.2,177.3 56.2,176.9 57.1,175.9 58,175.2 59.7,173.9 64.1,170.7 66,170.2
    75.5,330.8 75.3,332 75.2,333 75.4,334.2
    75.5,330.8 77.1,329.1 77.1,326.6 77.4,324.4 79.8,307.6 73.9,275.2 87.2,262.5 89.7,260.2 93.3,258.5 96.8,259.1
    75.1,149.8 75.1,146.9 74.3,144.1 73.8,141.3 73.3,138.3 73.1,135.3 72.7,132.3 72.5,130.6 72.1,128.9 72.4,127.1
    75.1,149.8 73.3,152.2 72.8,156.2 71.7,159 70.2,163 68.2,166.7 66,170.2
    75.1,149.8 75.5,150.1 75.8,150.3 76,150.8 77,152.4 77.4,154.6 78.2,156.5 79.9,160.7 82,164.8 83.5,169.1
    53.1,230.8 53.9,226.2 54.3,222.4 55.7,217.9 58.2,209.5 62.2,201.6 64.1,193 65.2,187.8 65.1,182.6 65.4,177.4 65.5,175 66.2,172.6 66,170.2
    53.1,230.8 53.6,232 53.9,233.3 54.6,234.5 55.8,236.7 57.6,238.4 58.5,240.7 59.6,243.5 59.4,246.5 60,249.4 60.3,251.2 64.5,262 58.7,258.9 55.4,257.2 56.1,252.7 53.8,250.3 50,251.4 51.5,259.5 52.9,262.1 54.4,265 58.7,267 57.7,270.9 57.5,271.6 57.1,272.2 56.4,272.4 55,272.7 52.2,270.6 51.1,269.8 49.2,268.6 46.9,267.4 45.5,265.6 44,263.9 40.7,255.3 40.5,253 40.2,248.8 41,244.2 41,240 41,237.1 40,234.1 40.2,231.2
    53.1,230.8 50.4,231.2 48.1,232.5 45.3,232.3 43.5,232.1 42,231.4 40.2,231.2
    99.5,340.9 99.1,340.4 98.9,340 98.6,339.5
    99.5,340.9 102.1,339.1 103.3,333.8 104.1,330.8 106.3,322.5 106.5,313.8 108.3,305.4 109.6,299.7 111.5,294.1 113,288.4 114.4,283.3 115.6,278 116.6,272.8 117.4,268.2 118,263.7 118.5,259 118.8,257.1 118.7,254.9 119.3,253 119.5,252.5 119.7,252.2 120,251.8
    96.8,259.1 100.6,258.4 103.4,260.6 104.9,264 106,266.4 106.5,269.1 106.9,271.7 109.2,287.1 103.2,301.6 100.8,316.5 100.1,320.8 99.7,325.1 99.4,329.4 99.2,332.4 99.7,336.8 98.6,339.5
    96.8,259.1 95.6,264.9 94.3,270.6 93.4,276.4 92.1,284.8 91.3,293.3 90.7,301.8 90.4,305.5 90,309.2 89.9,312.9
    107.5,134 106.8,131 104.6,127.2 103.5,124.2 101.1,118 97.6,102.4 91.2,99.5
    107.5,134 98.7,136.1 88.8,134.9 80.6,131.2 78,130 75.1,127.7 72.4,127.1
    75.4,334.2 74.4,336.3 73.7,338.5 74.1,340.8
    75.4,334.2 76,334.1 76.5,334 77,333.7 79.2,332.3 85.3,322.8 86.5,320.3 87.6,318.1 88.1,314.5 89.9,312.9
    91.2,99.5 87.6,105.3 83.6,111 78.3,115.4 76.1,117.2 72.1,119.2 70.5,121
    72.4,127.1 71.5,125.1 71.3,123 70.5,121
    89.9,312.9 91.1,315 91,317.9 91.5,320.3 92.2,324.3 95.6,337.1 98.6,339.5
    74.1,340.8 72.9,343.3 72.4,346.1 71.6,348.8 67.4,362.8 65.2,374.7 68.6,389.2
    105.2,202.1 103.7,200.2 101.1,199.8 98.9,198.8
    105.2,202.1 110.2,203.8 114.3,207.6 117.2,211.9 118.2,213.2 118.8,214.9 120,216
    98.9,194.6 99,196 99,197.4 98.9,198.8
    98.9,194.6 97.5,193.1 96.4,188.3 95.5,186 93.6,181.7 90.5,178.1 87.8,174.2 86.8,172.9 86,171.2 84.8,170 84.4,169.6 84,169.4 83.5,169.1
"""
private const val BACK_SHAPES = """
    =BODY -12 13 -18 -15 16 26 -34 33 -31 32 -21 20 23 28 42 47 -8 -4 6 37
    =TRAPS -3 1 40 -19 18 -25 24
    UPPER_BACK 40 44 -45 -41
    LATS 1 41 -30 32 -51 -2
    =LOWER_BACK -3 2 50 -48 49
    OBLIQUES 21 -51 50 -22
    GLUTES -9 11 49
    HAMSTRINGS -9 10 23 28 43 46 -36 37
    CALVES 4 7 -47 -5
    FOREARMS 26 -35 33 -27
    TRICEPS 16 27 -31 30 45 -17
    REAR_DELTS 15 19 44 -17
"""

/** The part of the grid the body takes up. */
const val FIGURE_LEFT = 36f
const val FIGURE_TOP = 7f
const val FIGURE_WIDTH = 168f
const val FIGURE_HEIGHT = 459f

/** One closed shape. `curve` starts with a point, and every six numbers after it are a cubic curve to the next one. `muscles` is empty for what nobody trains. */
class BodyPart(val muscles: List<Muscle>, val limb: Boolean, val curve: FloatArray) {
    /** The curve as many short lines, for finding out what's under a finger: x, y, x, y. */
    val outline: FloatArray = FloatArray((curve.size - 2) / 6 * STEPS * 2).also { out ->
        var x = curve[0]; var y = curve[1]; var at = 0
        for (i in 2 until curve.size step 6) {
            for (s in 1..STEPS) {
                val t = s / STEPS.toFloat(); val u = 1 - t
                fun on(a: Float, b: Float, c: Float, d: Float) = u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d
                out[at++] = on(x, curve[i], curve[i + 2], curve[i + 4]); out[at++] = on(y, curve[i + 1], curve[i + 3], curve[i + 5])
            }
            x = curve[i + 4]; y = curve[i + 5]
        }
    }
    val left get() = outline.filterIndexed { i, _ -> i % 2 == 0 }.min(); val right get() = outline.filterIndexed { i, _ -> i % 2 == 0 }.max()
    val top get() = outline.filterIndexed { i, _ -> i % 2 == 1 }.min(); val bottom get() = outline.filterIndexed { i, _ -> i % 2 == 1 }.max()

    /** Whether a line from here to the right crosses the edge an odd number of times. */
    fun contains(x: Float, y: Float): Boolean {
        var inside = false
        var j = outline.size - 2
        for (i in outline.indices step 2) {
            val ax = outline[i]; val ay = outline[i + 1]; val bx = outline[j]; val by = outline[j + 1]
            if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside
            j = i
        }
        return inside
    }

    /** How far this point is from the edge. */
    fun away(x: Float, y: Float): Float {
        var least = Float.MAX_VALUE
        var j = outline.size - 2
        for (i in outline.indices step 2) {
            val ax = outline[j]; val ay = outline[j + 1]; val dx = outline[i] - ax; val dy = outline[i + 1] - ay
            val long = dx * dx + dy * dy
            val t = if (long == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / long).coerceIn(0f, 1f)
            least = minOf(least, hypot(x - ax - t * dx, y - ay - t * dy))
            j = i
        }
        return least
    }

    val path: Path by lazy { Path().also { it.follow(curve); it.close() } }

    private companion object { const val STEPS = 8 }
}

private fun Path.follow(c: FloatArray) { moveTo(c[0], c[1]); for (i in 2 until c.size step 6) cubicTo(c[i], c[i + 1], c[i + 2], c[i + 3], c[i + 4], c[i + 5]) }

/** The same line from its other end. Points stay together, so only their order turns around. */
private fun FloatArray.backwards() = FloatArray(size) { i -> this[size - 2 - i / 2 * 2 + i % 2] }
private fun FloatArray.mirrored() = FloatArray(size) { i -> if (i % 2 == 0) 2 * BodySide.MIDDLE - this[i] else this[i] }
/** Goes on with another line. Where that one starts somewhere else, a straight line leads there. */
private fun FloatArray.then(o: FloatArray): FloatArray {
    val x = this[size - 2]; val y = this[size - 1]
    return if (hypot(o[0] - x, o[1] - y) < 0.01f) this + o.copyOfRange(2, o.size) else this + floatArrayOf(x, y, o[0], o[1], o[0], o[1]) + o.copyOfRange(2, o.size)
}

/** Everything on one side of the body, in the order it's drawn. */
class BodySide(val back: Boolean) {
    private val edges: List<FloatArray> = (if (back) BACK_EDGES else FRONT_EDGES).lines().filter { it.isNotBlank() }.map { l -> l.trim().split(' ', ',').map { it.toFloat() }.toFloatArray() }
    /** Where a plate ends at the middle, its twin does too, and they share this line. */
    private val seams = ArrayList<FloatArray>()
    val parts: List<BodyPart> = (if (back) BACK_SHAPES else FRONT_SHAPES).lines().filter { it.isNotBlank() }.flatMap { l ->
        val words = l.trim().split(' ')
        val names = words[0].removePrefix("=").split('+')
        val half = words.drop(1).map { w -> w.toInt().let { if (it > 0) edges[it - 1] else edges[-it - 1].backwards() } }.reduce { a, b -> a.then(b) }
        val muscles = names.mapNotNull { m -> Muscle.entries.firstOrNull { it.name == m } }
        val open = hypot(half[0] - half[half.size - 2], half[1] - half[half.size - 1]) > 0.01f
        val whole = words[0].startsWith("=")
        if (open && !whole) seams.add(floatArrayOf(half[0], half[1], half[0], half[1], half[half.size - 2], half[half.size - 1], half[half.size - 2], half[half.size - 1]))
        (if (whole) listOf(half.then(half.mirrored().backwards())) else listOf(half, half.mirrored())).map { BodyPart(muscles, names[0] == "LIMB", it) }
    }
    private val trained = parts.filter { it.muscles.isNotEmpty() }
    /** Every line of the drawing, each of them once. */
    val lines: Path by lazy { Path().also { p -> edges.forEach { p.follow(it); p.follow(it.mirrored()) }; seams.forEach { p.follow(it) } } }
    /** Which muscles share a shape. Most have one to themselves. */
    val plates: List<List<Muscle>> = trained.map { it.muscles }.distinct()
    val muscles: Set<Muscle> = plates.flatten().toSet()

    /** The plate that has this point inside its lines. On a line or in a gap thinner than a finger, it's the closest one, as long as that's within `reach`. */
    fun at(x: Float, y: Float, reach: Float): List<Muscle>? = (trained.firstOrNull { it.contains(x, y) } ?: trained.map { it to it.away(x, y) }.filter { it.second <= reach }.minByOrNull { it.second }?.first)?.muscles

    /** A place well inside each plate, on the left half of the body. */
    val where: Map<List<Muscle>, Pair<Float, Float>> by lazy { plates.associateWith { m ->
        val p = trained.filter { it.muscles == m && it.left < MIDDLE - 1 }.maxBy { (it.right - it.left) * (it.bottom - it.top) }
        val steps = (1..15).map { it / 16f }
        steps.flatMap { a -> steps.map { b -> (p.left + (p.right - p.left) * a) to (p.top + (p.bottom - p.top) * b) } }.filter { (x, y) -> p.contains(x, y) }.maxBy { (x, y) -> p.away(x, y) }
    } }

    /** How far each of those places is from its edge, so what's put there never reaches into a neighbor. */
    val room: Map<List<Muscle>, Float> by lazy { where.mapValues { (m, at) -> trained.first { it.muscles == m && it.contains(at.first, at.second) }.away(at.first, at.second) } }

    companion object {
        const val MIDDLE = 120f
        val front by lazy { BodySide(false) }
        val rear by lazy { BodySide(true) }
        fun of(back: Boolean) = if (back) rear else front
    }
}

/** What the body is drawn in: its lines, the lines of what stepped back, muscles without sets, and what nobody trains, such as hands and knees. */
class FigureTones(val line: Color, val dim: Color, val muscle: Color, val rest: Color)
/** Charcoal plates with light lines in the dark looks. In the light ones, the same steps between the card and the ink. */
val figureTones: FigureTones get() = Look.now.let { p ->
    if (p.dark) FigureTones(Color(0xFFE0E4EC).copy(alpha = 0.85f), Color(0xFF4A4F5A), Color(0xFF32353B), lerp(p.card.copy(alpha = 1f), Color.Black, 0.6f))
    else FigureTones(lerp(p.card, p.ink, 0.85f), lerp(p.card, p.ink, 0.38f), lerp(p.card, p.ink, 0.22f), lerp(p.card, p.ink, 0.08f)) }

/** The names of a plate's muscles together: "Front & Side Delts". */
val List<Muscle>.label: String get() = if (size < 2) firstOrNull()?.label.orEmpty() else { val a = first().label; val b = last().label; if (a.substringAfterLast(' ') == b.substringAfterLast(' ')) "${a.substringBeforeLast(' ')} & $b" else "$a & $b" }

/** What a tap on a plate means: the muscle that's chosen already, so it's let go again, or the one of them that got the most work. */
fun List<Muscle>.toPick(chosen: Muscle?, colors: Map<Muscle, Color>): Muscle = chosen?.takeIf { it in this } ?: colors.keys.firstOrNull { it in this } ?: first()

/** Puts the grid of the drawing onto the canvas. */
private inline fun DrawScope.onGrid(crossinline draw: DrawScope.() -> Unit) { val k = size.height / FIGURE_HEIGHT; withTransform({ scale(k, k, androidx.compose.ui.geometry.Offset.Zero); translate(-FIGURE_LEFT, -FIGURE_TOP) }) { draw() } }

/**
 * One side of the body, with every muscle on it to tap. `colors` are the ones that aren't gray, the ones that got the most work first, because where two share a plate
 * the first one colors it. The ones in `light` are only tinted, with a bright line around them. With one `chosen`, the others step back. `words` is what a screen reader
 * says for a plate. It's as wide as its height asks for.
 */
@Composable
fun BodyFigure(back: Boolean, colors: Map<Muscle, Color>, chosen: Muscle?, words: (List<Muscle>) -> String, modifier: Modifier = Modifier, light: Set<Muscle> = emptySet(), pick: (List<Muscle>) -> Unit) {
    val side = BodySide.of(back)
    val latest by rememberUpdatedState(pick)
    val tones = figureTones
    val faded by animateFloatAsState(if (chosen != null && chosen in side.muscles) 1f else 0f, tween(200), label = "others")
    val fills = side.plates.associateWith { p -> colors.keys.firstOrNull { it in p }.let { m -> animateColorAsState(if (m == null) tones.muscle else if (m in light) lerp(tones.muscle, colors.getValue(m), 0.25f) else colors.getValue(m), tween(260), label = p.label) } }
    val ground = CardBg; val ink = Ink
    BoxWithConstraints(modifier.aspectRatio(FIGURE_WIDTH / FIGURE_HEIGHT).testTag("body").pointerInput(side) {
        // Whatever size it's drawn in, a tap is turned back into a place on the grid
        detectTapGestures { p -> val k = FIGURE_HEIGHT / size.height; side.at(p.x * k + FIGURE_LEFT, p.y * k + FIGURE_TOP, 6.dp.toPx() * k)?.let { latest(it) } }
    }) {
        Canvas(Modifier.matchParentSize()) {
            onGrid {
                // A small one still needs a line that can be seen
                val pen = Stroke(maxOf(1.7f, 0.75.dp.toPx() * FIGURE_HEIGHT / size.height), cap = StrokeCap.Round, join = StrokeJoin.Round)
                side.parts.forEach { p -> drawPath(p.path, if (p.muscles.isEmpty()) (if (p.limb) tones.muscle else tones.rest) else lerp(fills.getValue(p.muscles).value, ground.copy(alpha = 1f), faded * 0.5f)) }
                // Each line once and on top of the colors, so neighbors share it
                drawPath(side.lines, lerp(tones.line, tones.dim, faded), style = pen)
                // Lightly tinted ones get their line from their own color
                side.parts.filter { p -> colors.keys.firstOrNull { it in p.muscles } in light }.forEach { p -> drawPath(p.path, lerp(colors.getValue(colors.keys.first { it in p.muscles }), tones.dim, faded * 0.6f), style = pen) }
                if (chosen != null && faded > 0f) side.parts.filter { chosen in it.muscles }.let { mine -> mine.forEach { drawPath(it.path, fills.getValue(it.muscles).value) }; mine.forEach { drawPath(it.path, ink, style = Stroke(2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
            }
        }
        // For screen readers, which go from one muscle to the next instead of tapping a place
        val unit = maxHeight / FIGURE_HEIGHT
        // Android would make each of these places as large as a finger, so they'd lie over each other. Here they end where the muscle does.
        val config = LocalViewConfiguration.current
        val exact = remember(config) { object : ViewConfiguration by config { override val minimumTouchTargetSize get() = DpSize.Zero } }
        CompositionLocalProvider(LocalViewConfiguration provides exact) { side.where.forEach { (m, at) ->
            val reach = (unit * side.room.getValue(m) * 0.7f).coerceIn(3.dp, 14.dp)
            Box(Modifier.offset(unit * (at.first - FIGURE_LEFT) - reach, unit * (at.second - FIGURE_TOP) - reach).size(reach * 2).semantics { contentDescription = words(m); role = Role.Button; selected = chosen in m; onClick("Show ${m.label}") { latest(m); true } })
        } }
    }
}

/** One side as a small picture. The gaps between the shapes are the color behind it. */
@Composable
fun MiniSide(back: Boolean, colors: Map<Muscle, Color>, height: Dp, modifier: Modifier = Modifier) {
    val side = BodySide.of(back)
    val tones = figureTones
    val gap = CardBg.copy(alpha = 1f)
    // Without lines, charcoal would drown in a dark card, so the small one is a step brighter
    val plain = lerp(tones.muscle, Ink, if (Look.now.dark) 0.22f else 0f); val rest = lerp(tones.muscle, Ink, if (Look.now.dark) 0.08f else 0f)
    Canvas(modifier.size(height * (FIGURE_WIDTH / FIGURE_HEIGHT), height)) {
        onGrid {
            side.parts.forEach { p -> drawPath(p.path, if (p.muscles.isEmpty()) (if (p.limb) plain else rest) else colors.keys.firstOrNull { it in p.muscles }?.let { colors.getValue(it) } ?: plain) }
            // As thin as a line can be there without filling the picture
            drawPath(side.lines, gap, style = Stroke((2.4f * 90.dp.toPx() / size.height).coerceIn(1.3f, 3.6f), join = StrokeJoin.Round))
        }
    }
}

/** Front and back next to each other: which muscles a workout is for, at a glance. */
@Composable
fun MiniBody(colors: Map<Muscle, Color>, height: Dp, modifier: Modifier = Modifier) {
    val said = if (colors.isEmpty()) "No muscles yet" else "Works ${colors.keys.joinToString { it.label.lowercase() }}"
    Row(modifier.semantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { MiniSide(false, colors, height); MiniSide(true, colors, height) }
}

/** The trained ones, the most trained first. */
private fun ranked(sets: Map<Muscle, Double>): Map<Muscle, Double> = sets.toList().filter { it.second > 0 }.sortedByDescending { it.second }.toMap()

/** What a workout is for in the accent, and what helps along in a softer one. `sets` counts for each muscle, a helping one with less. */
fun workColors(sets: Map<Muscle, Double>): Map<Muscle, Color> {
    val most = sets.values.maxOrNull()?.takeIf { it > 0 } ?: return emptyMap()
    val quiet = figureTones.muscle; val full = fillOf(Accent)
    return ranked(sets).mapValues { (_, n) -> if (n >= most * 0.5) full else lerp(quiet, full, 0.5f) }
}

/**
 * Gray without sets, blue under the target, green on it and coral over it. They mean something, so like warnings they stay the same in every palette. The sign
 * next to each word says the same without color. `fill` is for areas, which can be softer than text.
 */
fun volumeColor(s: VolumeState, fill: Boolean = false): Color = Look.now.dark.let { dark -> when (s) {
    VolumeState.NONE -> Muted
    VolumeState.UNDER -> if (dark) (if (fill) Color(0xFF4D96FF) else Color(0xFF7FB3FF)) else if (fill) Color(0xFF4D96FF) else Color(0xFF1F5FB8)
    VolumeState.IN -> if (dark || fill) Color(0xFF00C896) else Color(0xFF00775A)
    VolumeState.OVER -> if (dark) (if (fill) Color(0xFFFF6B6B) else Color(0xFFFF8A8A)) else if (fill) Color(0xFFFF6B6B) else Color(0xFFB83232)
} }
fun volumeColors(sets: Map<Muscle, Double>, rules: VolumeRules): Map<Muscle, Color> = ranked(sets).mapValues { volumeColor(volumeState(it.value, rules), fill = true) }
/** The ones under the target, which the map only tints. */
fun lightVolume(sets: Map<Muscle, Double>, rules: VolumeRules): Set<Muscle> = sets.filterValues { volumeState(it, rules) == VolumeState.UNDER }.keys

/** Which muscles are meant, by the names in an anatomy book. */
val Muscle.anatomy: String get() = when (this) {
    Muscle.CHEST -> "Pectoralis major"; Muscle.FRONT_DELTS -> "Front part of the deltoid"; Muscle.SIDE_DELTS -> "Middle part of the deltoid"; Muscle.REAR_DELTS -> "Back part of the deltoid"
    Muscle.BICEPS -> "Biceps brachii, brachialis and coracobrachialis"; Muscle.TRICEPS -> "Triceps brachii and anconeus"; Muscle.FOREARMS -> "Brachioradialis, and what bends and stretches your wrist and fingers"
    Muscle.ABS -> "Rectus abdominis"; Muscle.OBLIQUES -> "External and internal obliques"; Muscle.TRAPS -> "Upper part of the trapezius"; Muscle.UPPER_BACK -> "Middle and lower trapezius, rhomboids, infraspinatus and teres"
    Muscle.LATS -> "Latissimus dorsi"; Muscle.LOWER_BACK -> "Erector spinae"; Muscle.GLUTES -> "Gluteus maximus, medius and minimus"; Muscle.QUADS -> "Rectus femoris and the three vastus muscles"
    Muscle.HAMSTRINGS -> "Biceps femoris, semitendinosus and semimembranosus"; Muscle.ADDUCTORS -> "Adductors, gracilis and pectineus"; Muscle.CALVES -> "Gastrocnemius and soleus"
}
