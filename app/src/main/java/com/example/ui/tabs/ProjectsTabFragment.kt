package com.example.ui.tabs

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import com.example.MainActivity
import com.example.data.HomeCatalog
import com.example.databinding.FragmentProjectsTabBinding
import com.example.ui.adapters.ProjectCardAdapter
import com.example.ui.editor.EditorActivity

class ProjectsTabFragment : Fragment() {

    private var _binding: FragmentProjectsTabBinding? = null
    private val binding get() = _binding!!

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
            (activity as? MainActivity)?.launchImagePicker()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
