package io.github.equusmap.net

import android.location.Location
import io.github.equusmap.data.Place
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route

data class Point(val lat: Double, val lon: Double)

val Place.point get() = Point(lat, lon)
val Location.point get() = Point(latitude, longitude)
val GeographicCoordinate.point get() = Point(lat, lng)
val Route.line get() = geometry.map { it.point }
