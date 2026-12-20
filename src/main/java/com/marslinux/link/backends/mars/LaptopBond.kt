package com.marslinux.link.backends.mars

internal object LaptopBond {
    fun old(heldHere: Boolean, heldByLaptop: Boolean?, laptopAwaitsAClaim: Boolean?): Boolean =
        heldHere && heldByLaptop == false && laptopAwaitsAClaim != true
}
