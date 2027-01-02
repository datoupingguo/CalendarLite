package com.example.calendarlite.ui.detail

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentManager
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.example.calendarlite.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import java.time.LocalDateTime

/**
 * 事件详情弹层的外壳:用 ViewPager2 装一串"某天的某个事件"页面,实现左右滑动切天。
 *
 * 依据截图+用户确认:左右滑动 = 跨天切换到前一天/后一天的事件(不是同一天多事件间切换)。
 * 传入的 occurrences 列表顺序由调用方(月历/三日视图)决定,通常是"按日期排序后展平的列表"。
 *
 * UI还原修复:之前用 BottomSheetDialogFragment 默认的白色/深色整页面板,贴边铺满屏幕宽度。
 * 现在让外层弹层背景透明,卡片样式(圆角、左右留白、能看到相邻卡片边缘)改到每一页自己的
 * 布局里做(见 fragment_event_detail_page.xml),这里只负责把 ViewPager2 相邻页面的间距
 * 撑开,避免滑动时两张卡片贴在一起。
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

        // UI还原修复:给相邻页面之间加一点间距,配合 ViewPager2 的左右 padding,
        // 让滑动时屏幕边缘能露出相邻卡片的一条边,而不是贴在一起没有缝隙。
        val pageMarginPx = (12 * resources.displayMetrics.density).toInt()
        pager.setPageTransformer { page, position ->
            page.translationX = -pageMarginPx * position
        }
    }

    override fun onStart() {
        super.onStart()
        // UI还原修复:默认的 BottomSheetDialog 会给内容套一层白色/主题色的圆角面板,
        // 和截图里"暗色背景+悬浮圆角卡片"的效果冲突——这里把那层面板背景改透明,
        // 圆角卡片的视觉效果完全交给每一页自己的布局(shape_detail_header_bg /
        // shape_detail_body_bg)来画。
        val bottomSheet = (dialog as? BottomSheetDialog)
            ?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        bottomSheet?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }
}
