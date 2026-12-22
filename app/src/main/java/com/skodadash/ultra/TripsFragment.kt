package com.skodadash.ultra

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.skodadash.ultra.databinding.FragmentTripsBinding
import com.skodadash.ultra.databinding.ItemMonthBinding
import com.skodadash.ultra.databinding.ItemTripBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class TripsFragment : Fragment(R.layout.fragment_trips) {
    private var ui: FragmentTripsBinding? = null
    private var loaded = TripLoadResult(emptyList(), 0)
    private var filter = TripFilter()
    private val adapter = TripAdapter()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentTripsBinding.bind(view).also { this.ui = it }
        ui.list.adapter = adapter
        ui.query.doAfterTextChanged {
            filter = filter.copy(query = it.toString())
            refresh()
        }
        ui.filters.setOnCheckedStateChangeListener { _, checked ->
            filter = filter.copy(category = when (checked.firstOrNull()) {
                R.id.filterPrivate -> TripCategory.PRIVATE
                R.id.filterCommute -> TripCategory.COMMUTE
                R.id.filterBusiness -> TripCategory.BUSINESS
                R.id.filterNone -> TripCategory.NONE
                else -> null
            })
            refresh()
        }
        ui.exportCsv.setOnClickListener { export() }
    }

    override fun onResume() {
        super.onResume()
        // Auch nach dem Bearbeiten oder Löschen in der Detailansicht
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val storage = TripStorage.get(requireContext())
                loaded = withContext(Dispatchers.IO) { storage.loadAll() }
                refresh()
            } catch (e: IOException) {
                Log.e("TripsFragment", "Fahrten nicht lesbar", e)
                showEmpty("Fahrten können gerade nicht gelesen werden. Ist der Speicher voll?")
            }
        }
    }

    private fun refresh() {
        val shown = filter.apply(loaded.trips)
        adapter.show(shown)
        showEmpty(when {
            loaded.trips.isEmpty() && loaded.unreadable == 0 -> "Noch keine Fahrten.\nStarte eine im Cockpit oder schalte dort die Automatik ein."
            shown.isEmpty() && loaded.trips.isNotEmpty() -> "Keine Fahrt passt zur Suche."
            loaded.trips.isEmpty() -> "Die Fahrten sind beschädigt. Die Daten liegen weiter auf dem Gerät."
            else -> null
        })
    }

    private fun showEmpty(text: String?) {
        val ui = ui ?: return
        ui.empty.isVisible = text != null
        ui.emptyText.text = text
        ui.exportCsv.isEnabled = text == null
    }

    /** Teilt genau die Fahrten, die gerade in der Liste stehen. */
    private fun export() {
        viewLifecycleOwner.lifecycleScope.launch {
            val settings = SettingsRepository(requireContext().applicationContext)
            val csv = CsvWriter.write(filter.apply(loaded.trips), settings.getEngineType(), settings.getCosts())
            if (!FileSharing.share(requireContext(), "Fahrten.csv", "text/csv", csv, "Fahrten teilen")) main.toast("Teilen nicht möglich")
        }
    }

    override fun onDestroyView() {
        ui = null
        super.onDestroyView()
    }
}

/** Fahrten, nach Monaten gruppiert. */
class TripAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private class Month(val name: String, val sum: String)
    private class TripHolder(val row: ItemTripBinding) : RecyclerView.ViewHolder(row.root)
    private class MonthHolder(val row: ItemMonthBinding) : RecyclerView.ViewHolder(row.root)

    private var rows: List<Any> = emptyList()

    @android.annotation.SuppressLint("NotifyDataSetChanged") // Suche und Filter ändern die ganze Liste auf einmal
    fun show(trips: List<TripData>) {
        rows = trips.groupBy { TripFormat.month(it.startTime) }.flatMap { (month, group) ->
            listOf(Month(month, "${group.size} · ${TripFormat.distance(group.sumOf { it.distanceMeters })}")) + group
        }
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size
    override fun getItemViewType(position: Int) = if (rows[position] is Month) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (type == 0) MonthHolder(ItemMonthBinding.inflate(inflater, parent, false)) else TripHolder(ItemTripBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = rows[position]
        if (holder is MonthHolder && row is Month) {
            holder.row.monthName.text = row.name
            holder.row.monthSum.text = row.sum
        } else if (holder is TripHolder && row is TripData) {
            holder.row.show(row)
        }
    }
}
