package com.example.ui.tabs

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.MainActivity
import com.example.R
import com.example.data.HomeCatalog
import com.example.databinding.FragmentProjectsTabBinding
import com.example.engine.EditorSessionManager
import com.example.engine.PixoraProjectRepository
import com.example.model.PixoraProjectSummary
import com.example.ui.adapters.ProjectCardAdapter
import com.example.ui.adapters.SavedProjectAdapter
import com.example.ui.editor.EditorActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.io.File

class ProjectsTabFragment : Fragment() {

    private var _binding: FragmentProjectsTabBinding? = null
    private val binding get() = _binding!!
    private lateinit var savedAdapter: SavedProjectAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentProjectsTabBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        savedAdapter = SavedProjectAdapter(
            onOpen = { summary -> openSavedProject(summary) },
            onDelete = { summary -> confirmDeleteProject(summary) }
        )
        binding.rvSavedWorkspaceProjects.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSavedWorkspaceProjects.adapter = savedAdapter

        binding.rvProjectsGrid.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvProjectsGrid.adapter = ProjectCardAdapter(HomeCatalog.getRecentProjects()) { project ->
            startActivity(
                EditorActivity.createDrawableIntent(
                    context = requireContext(),
                    drawableRes = project.thumbRes
                )
            )
        }

        binding.btnProjectsPickPhoto.setOnClickListener {
            (activity as? MainActivity)?.openProjectEntrySheet()
        }
        binding.btnProjectsImportFile.setOnClickListener {
            (activity as? MainActivity)?.launchProjectImporter()
        }

        refreshSavedProjects()
    }

    override fun onResume() {
        super.onResume()
        refreshSavedProjects()
    }

    private fun refreshSavedProjects() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val list = PixoraProjectRepository.listWorkspaceProjects(ctx)
            if (_binding == null) return@launch
            savedAdapter.submitList(list)
            binding.tvSavedProjectsEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.rvSavedWorkspaceProjects.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun openSavedProject(summary: PixoraProjectSummary) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = PixoraProjectRepository.loadProjectFromFile(ctx, File(summary.filePath))
            loaded.onSuccess { project ->
                EditorSessionManager.setPendingProjectLaunch(project)
                startActivity(EditorActivity.createPendingProjectIntent(ctx))
            }.onFailure { err ->
                view?.let { v ->
                    Snackbar.make(
                        v,
                        getString(R.string.project_import_failed, err.message ?: "Unreadable project"),
                        Snackbar.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun confirmDeleteProject(summary: PixoraProjectSummary) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.projects_delete_confirm_title)
            .setMessage(getString(R.string.projects_delete_confirm_msg, summary.projectName))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.projects_delete_btn) { _, _ ->
                PixoraProjectRepository.deleteWorkspaceProject(summary.filePath)
                refreshSavedProjects()
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
