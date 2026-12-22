package com.skodadash.ultra

import android.content.Context
import android.content.Intent
import com.skodadash.ultra.databinding.ItemTripBinding

/** Eine Fahrt als Zeile, auf der Startseite und in der Liste. */
fun ItemTripBinding.show(trip: TripData) {
    tripName.text = TripFormat.title(trip)
    tripDistance.text = TripFormat.distance(trip.distanceMeters)
    tripDetails.text = listOfNotNull(
        TripFormat.duration(trip.durationSec),
        "max ${trip.maxSpeedKmh.toInt()} km/h",
        trip.category.label.takeIf { trip.category != TripCategory.NONE }
    ).joinToString(" · ")
    tripRoute.show(trip.preview)
    tripCard.setOnClickListener { it.context.openTrip(trip.id) }
}

fun Context.openTrip(id: Long) = startActivity(Intent(this, TripDetailActivity::class.java).putExtra(TripDetailActivity.EXTRA_ID, id))
