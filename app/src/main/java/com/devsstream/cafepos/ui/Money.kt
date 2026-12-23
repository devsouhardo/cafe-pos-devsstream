package com.devsstream.cafepos.ui

/** Shows an amount of 0 or more, such as 22000 poisha as "220.00 BDT". */
fun formatBdt(poisha: Long): String =
    "${poisha / 100}.${(poisha % 100).toString().padStart(2, '0')} BDT"
