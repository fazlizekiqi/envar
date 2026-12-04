package com.fazlizekiqi.envar;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

@Service(Service.Level.PROJECT)
@State(name = "EnVarSources", storages = @Storage(StoragePathMacros.WORKSPACE_FILE))
public final class EnvSourceSettings implements PersistentStateComponent<EnvSourceSettings.State> {

    public static class State {
        public List<SourceEntry> sources = new ArrayList<>();
        public String selected = "";
    }

    private State state = new State();

    public EnvSourceSettings() {
    }

    public EnvSourceSettings(Project project) {
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State state) {
        this.state = state;
    }

    public List<SourceEntry> getSources() {
        return state.sources;
    }

    public SourceEntry find(String name) {
        return state.sources.stream().filter(s -> s.name.equals(name)).findFirst().orElse(null);
    }

    public boolean add(SourceEntry entry) {
        if (find(entry.name) != null) return false;
        state.sources.add(entry);
        return true;
    }

    public void remove(SourceEntry entry) {
        state.sources.removeIf(s -> s.name.equals(entry.name));
        if (entry.name.equals(state.selected)) state.selected = "";
    }

    public SourceEntry getSelected() {
        return state.selected == null || state.selected.isEmpty() ? null : find(state.selected);
    }

    public void setSelected(SourceEntry entry) {
        state.selected = entry == null ? "" : entry.name;
    }
}
