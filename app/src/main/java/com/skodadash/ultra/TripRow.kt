package com.skodadash.ultra

import android.content.Intent
import com.skodadash.ultra.databinding.ItemTripBinding

/** Eine Fahrt als Zeile, auf der Startseite und in der Liste. */
fun ItemTripBinding.show(trip: TripData) {
    tripName.text = trip.customName.ifEmpty { StatsHelper.suggestTripName(trip) }
    tripTime.text = listOfNotNull(
        TripFormat.dayAndClock(trip.startTime),
        trip.category.label.takeIf { trip.category != TripCategory.NONE },
        "automatisch".takeIf { trip.isAuto }
    ).joinToString(" · ")
    tripDistance.text = TripFormat.distance(trip.distanceMeters)
    tripDetails.text = "${TripFormat.duration(trip.durationSec)} · max ${trip.maxSpeedKmh.toInt()} km/h"
    tripRoute.show(trip.preview)
    tripCard.setOnClickListener {
        it.context.startActivity(Intent(it.context, TripDetailActivity::class.java).putExtra(TripDetailActivity.EXTRA_ID, trip.id))
    }
}
