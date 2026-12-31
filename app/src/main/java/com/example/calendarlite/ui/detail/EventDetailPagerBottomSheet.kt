package com.example.calendarlite.ui.detail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentManager
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.example.calendarlite.R
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.time.LocalDateTime

/**
 * 事件详情弹层的外壳:用 ViewPager2 装一串"某天的某个事件"页面,实现左右滑动切天。
 *
 * 【依据截图+用户确认】左右滑动 = 跨天切换到前一天/后一天的事件(不是同一天多事件间切换)。
 * 传入的 occurrences 列表顺序由调用方(月历/三日视图)决定,通常是"按日期排序后展平的列表"。
 */
class EventDetailPagerBottomSheet : BottomSheetDialogFragment() {

    data class OccurrenceRef(val eventId: String, val occurrenceStart: LocalDateTime)

    private var occurrences: List<OccurrenceRef> = emptyList()
    private var initialIndex: Int = 0

    companion object {
        fun show(fragmentManager: FragmentManager, occurrences: List<OccurrenceRef>, initialIndex: Int) {
            if (occurrences.isEmpty()) return
            EventDetailPagerBottomSheet().apply {
                this.occurrences = occurrences
                this.initialIndex = initialIndex.coerceIn(0, occurrences.size - 1)
            }.show(fragmentManager, "event_detail_pager")
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_event_detail_pager, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val pager = view.findViewById<ViewPager2>(R.id.pager_event_detail)
        pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = occurrences.size
            override fun createFragment(position: Int): androidx.fragment.app.Fragment {
                val ref = occurrences[position]
                return EventDetailPageFragment.newInstance(ref.eventId, ref.occurrenceStart)
            }
        }
        pager.setCurrentItem(initialIndex, false)
    }
}
