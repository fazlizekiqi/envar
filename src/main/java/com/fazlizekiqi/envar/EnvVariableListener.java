package com.fazlizekiqi.envar;

import com.intellij.execution.CommonProgramRunConfigurationParameters;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunManagerListener;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.RunConfiguration;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.messages.MessageBusConnection;
import groovyjarjarantlr4.v4.runtime.misc.NotNull;
import org.sonatype.inject.Nullable;

import javax.swing.*;
import javax.swing.event.TableModelEvent;
import javax.swing.event.TableModelListener;
import javax.swing.table.DefaultTableModel;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

@Service(Service.Level.PROJECT)
public final class EnvVariableListener {
    private DefaultTableModel tableModel;
    private JBLabel label;
    private final Project project;
    private JTable envTable;
    private boolean updatingTable = false;  // Flag to prevent recursive updates
    private SourceEntry activeSource;  // null means the selected run configuration is shown
    private boolean loadingSource = false;

    public EnvVariableListener(Project project) {
        this.project = project;
    }

    public void init(DefaultTableModel tableModel, JBLabel label, JTable envTable) {
        this.tableModel = tableModel;
        this.label = label;
        this.envTable = envTable;

        subscribeToRunManager();
        addTableChangeListener();
    }

    private void subscribeToRunManager() {
        MessageBusConnection connection = project.getMessageBus().connect();
        connection.subscribe(RunManagerListener.TOPIC, new RunManagerListener() {
            @Override
            public void runConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings) {
                updateTableFromConfiguration();
            }

            @Override
            public void runConfigurationSelected(@Nullable RunnerAndConfigurationSettings settings) {
                updateTableFromConfiguration();
            }
        });
    }

    public SourceEntry getActiveSource() {
        return activeSource;
    }

    public void setActiveSource(SourceEntry source) {
        this.activeSource = source;
        if (source == null) {
            updateTableFromConfiguration();
        } else {
            loadActiveSource();
        }
    }

    public void loadActiveSource() {
        if (activeSource == null) return;
        loadingSource = true;
        try {
            updateTable(SourceFileCodec.read(Path.of(activeSource.path)), false);
            label.setText("Source : " + activeSource.name + " (" + activeSource.path + ")");
        } catch (Exception e) {
            tableModel.setRowCount(0);
            label.setText("Source : " + activeSource.name);
            Messages.showErrorDialog(project, "Could not read " + activeSource.path + ":\n" + e.getMessage(), "EnVar");
        } finally {
            loadingSource = false;
        }
    }

    private void saveActiveSource() {
        if (activeSource == null || loadingSource) return;
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            Object key = tableModel.getValueAt(i, 0);
            Object value = tableModel.getValueAt(i, 1);
            if (key == null || key.toString().isBlank() || MyToolWindowFactory.NEW_KEY.equals(key)
                    || MyToolWindowFactory.NEW_VARIABLE.equals(value)) continue;  // unfinished new row
            values.put(key.toString().trim(), value == null ? "" : value.toString());
        }
        try {
            Path path = Path.of(activeSource.path);
            SourceFileCodec.write(path, values);
            VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
            if (file != null) VfsUtil.markDirtyAndRefresh(true, false, false, file);
        } catch (Exception e) {
            Messages.showErrorDialog(project, "Could not save " + activeSource.path + ":\n" + e.getMessage(), "EnVar");
        }
    }

    void updateTableFromConfiguration() {
        if (activeSource != null) return;  // A file source is being shown
        if (updatingTable) return;  // Prevent recursive updates

        updatingTable = true;  // Set the flag to prevent recursion

        SwingUtilities.invokeLater(() -> {
            RunManager instance = RunManager.getInstance(project);
            RunnerAndConfigurationSettings selectedConfiguration = instance.getSelectedConfiguration();

            if (selectedConfiguration != null) {
                RunConfiguration configuration = selectedConfiguration.getConfiguration();
                if (configuration instanceof CommonProgramRunConfigurationParameters) {
                    CommonProgramRunConfigurationParameters cmn = (CommonProgramRunConfigurationParameters) configuration;

                    Map<String, String> newEnvs = cmn.getEnvs();
                    updateTable(newEnvs);
                    label.setText("Current configuration : " + configuration.getName());
                }
            }
            updatingTable = false;  // Reset the flag after update
        });
    }

    private void updateTable(Map<String, String> newData) {
        updateTable(newData, true);
    }

    private void updateTable(Map<String, String> newData, boolean sorted) {
        tableModel.setRowCount(0);  // Clear existing rows
        Map<String, String> treeMap = sorted ? new TreeMap<>(newData) : newData;
        treeMap.forEach((key, value) -> tableModel.addRow(new Object[]{key, value}));
    }

    public void deleteRow(int selectedRow){
        if (selectedRow < 0) return;
        this.tableModel.removeRow(selectedRow);
        if (activeSource != null) {
            saveActiveSource();
            return;
        }
        this.updatingTable = false;
        updateRunConfigurationFromTable();
    }

    private void addTableChangeListener() {
        tableModel.addTableModelListener(e -> {
            if (e.getType() == TableModelEvent.UPDATE) {
                if (activeSource != null) {
                    saveActiveSource();
                } else {
                    updateRunConfigurationFromTable();
                }
            }
        });
    }

    private void updateRunConfigurationFromTable() {
        if (updatingTable) return;  // Prevent recursive updates

        updatingTable = true;  // Set the flag to prevent recursion

        SwingUtilities.invokeLater(() -> {
            RunManager instance = RunManager.getInstance(project);
            RunnerAndConfigurationSettings selectedConfiguration = instance.getSelectedConfiguration();

            if (selectedConfiguration != null) {
                RunConfiguration configuration = selectedConfiguration.getConfiguration();
                if (configuration instanceof CommonProgramRunConfigurationParameters) {
                    CommonProgramRunConfigurationParameters cmn =
                            (CommonProgramRunConfigurationParameters) configuration;

                    Map<String, String> updatedEnvs = new HashMap<>();
                    for (int i = 0; i < tableModel.getRowCount(); i++) {
                        String key = (String) tableModel.getValueAt(i, 0);
                        String value = (String) tableModel.getValueAt(i, 1);
                        updatedEnvs.put(key, value);
                    }

                    cmn.setEnvs(updatedEnvs);
                    instance.setTemporaryConfiguration(selectedConfiguration);
                }
            }

            updatingTable = false;  // Reset the flag after update
        });
    }
}
