package com.example.calendarlite.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.calendarlite.R
import com.example.calendarlite.data.AppDatabase
import com.example.calendarlite.sync.SyncConflictLogEntity
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

/**
 * 同步冲突记录列表,对应需求文档"冲突不中断全同步,但要给用户可见的提示与处理入口"。
 *
 * 【未实现】"处理入口"目前只做到"展示+标记已读/清除",没有做到"点一条冲突直接跳转去
 * 手动解决那条日程的冲突"(比如展示服务器版本和本地版本让用户选择保留哪个)——
 * 真正的冲突解决交互比展示复杂得多,这里先把"用户能看到冲突"这个最低要求做到。
 */
class SyncConflictActivity : AppCompatActivity() {

    private lateinit var db: AppDatabase
    private lateinit var adapter: ConflictAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sync_conflicts)
        db = AppDatabase.getInstance(applicationContext)

        val recyclerView = findViewById<RecyclerView>(R.id.recycler_conflicts)
        val emptyText = findViewById<TextView>(R.id.text_empty)
        val clearButton = findViewById<Button>(R.id.button_clear_acknowledged)

        adapter = ConflictAdapter { conflict ->
            lifecycleScope.launch {
                db.syncConflictLogDao().acknowledge(conflict.id)
                reload(recyclerView, emptyText)
            }
        }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        clearButton.setOnClickListener {
            lifecycleScope.launch {
                db.syncConflictLogDao().clearAcknowledged()
                reload(recyclerView, emptyText)
            }
        }

        reload(recyclerView, emptyText)
    }

    private fun reload(recyclerView: RecyclerView, emptyText: TextView) {
        lifecycleScope.launch {
            val logs = db.syncConflictLogDao().getAll()
            adapter.submitList(logs)
            emptyText.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private class ConflictAdapter(
        private val onAcknowledge: (SyncConflictLogEntity) -> Unit
    ) : RecyclerView.Adapter<ConflictAdapter.ViewHolder>() {

        private var items: List<SyncConflictLogEntity> = emptyList()
        private val formatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

        fun submitList(newItems: List<SyncConflictLogEntity>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_sync_conflict, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.message.text = item.message
            holder.time.text = item.occurredAt.format(formatter) + if (item.acknowledged) "  (已处理)" else ""
            holder.itemView.setOnClickListener { onAcknowledge(item) }
            holder.itemView.alpha = if (item.acknowledged) 0.5f else 1f
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val message: TextView = itemView.findViewById(R.id.text_conflict_message)
            val time: TextView = itemView.findViewById(R.id.text_conflict_time)
        }
    }
}
