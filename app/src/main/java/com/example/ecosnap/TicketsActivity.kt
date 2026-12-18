package com.example.ecosnap

import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.ecosnap.databinding.ActivityTicketsBinding
import com.example.ecosnap.ui.TicketsAdapter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class TicketsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTicketsBinding
    private lateinit var adapter: TicketsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityTicketsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        binding.toolbarTickets.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        binding.toolbarTickets.setNavigationOnClickListener { finish() }

        adapter = TicketsAdapter()
        binding.rvTickets.apply {
            layoutManager = LinearLayoutManager(this@TicketsActivity)
            adapter = this@TicketsActivity.adapter
        }

        val app = application as EcoSnapApplication
        val repo = app.repository
        val roleManager = app.sessionRoleManager

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                roleManager.sessionState
                    .flatMapLatest { session ->
                        if (session.role == com.example.ecosnap.auth.SessionRoleManager.Role.ADMIN) {
                            repo.observeAllTickets()
                        } else {
                            repo.observeTicketsForOwner(roleManager.currentUserEmail())
                        }
                    }
                    .collect { tickets ->
                        adapter.submitList(tickets)
                        binding.tvEmptyTickets.visibility = if (tickets.isEmpty()) View.VISIBLE else View.GONE
                        binding.rvTickets.visibility = if (tickets.isEmpty()) View.GONE else View.VISIBLE
                    }
            }
        }
    }
}
