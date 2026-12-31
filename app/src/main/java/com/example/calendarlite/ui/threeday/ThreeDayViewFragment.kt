package com.example.calendarlite.ui.threeday

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.example.calendarlite.R
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.ui.main.CalendarViewModel
import java.time.LocalDate

/**
 * 三日视图页。【依据截图】三列、小时网格、全天事件横条、当前时间红线。
 * 全天事件横条这一行还没接(见 ThreeDayGridView 的说明),本文件先把三列的小时网格跑通。
 */
class ThreeDayViewFragment : Fragment() {

    private val viewModel: CalendarViewModel by viewModels {
        object : androidx.lifecycle.ViewModelProvider.Factory {
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return CalendarViewModel(AppDatabase.getInstance(requireContext())) as T
            }
        }
    }

    private lateinit var gridView: ThreeDayGridView
    private var anchorDate: LocalDate = LocalDate.now()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_three_day_view, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        gridView = view.findViewById(R.id.view_three_day_grid)

        viewModel.visibleRangeOccurrences.observe(viewLifecycleOwner) { occurrencesByDate ->
            val dates = listOf(anchorDate, anchorDate.plusDays(1), anchorDate.plusDays(2))
            gridView.submit(dates, occurrencesByDate)
        }

        viewModel.loadRange(anchorDate, anchorDate.plusDays(2))

        // 滚动到接近当前时间的位置,而不是永远从0点开始——这是个体验细节,
        // 具体滚动位置的计算(ScrollView.post { scrollTo(...) })还没接,先留 TODO 不假装做了。
    }
}
