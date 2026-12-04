package com.fazlizekiqi.envar;

import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

public class AddSourceDialog extends DialogWrapper {
    private final EnvSourceSettings settings;
    private final JBTextField nameField = new JBTextField(30);
    private final TextFieldWithBrowseButton pathField = new TextFieldWithBrowseButton();

    public AddSourceDialog(Project project, EnvSourceSettings settings) {
        super(project, true);
        this.settings = settings;
        setTitle("Add Source");

        FileChooserDescriptor descriptor = new FileChooserDescriptor(true, false, false, false, false, false)
                .withFileFilter(file -> SourceFileCodec.isSupported(file.getName()))
                .withTitle("Select Config File")
                .withDescription("Supported: .env, .properties, .yaml, .yml");
        pathField.addBrowseFolderListener("Select Config File", "Supported: .env, .properties, .yaml, .yml",
                project, descriptor);
        init();
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(4, 4, 4, 4);
        gbc.anchor = GridBagConstraints.WEST;

        gbc.gridx = 0;
        gbc.gridy = 0;
        panel.add(new JBLabel("Name:"), gbc);
        gbc.gridx = 1;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        panel.add(nameField, gbc);

        gbc.gridx = 0;
        gbc.gridy = 1;
        gbc.weightx = 0;
        gbc.fill = GridBagConstraints.NONE;
        panel.add(new JBLabel("File:"), gbc);
        gbc.gridx = 1;
        gbc.weightx = 1;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        panel.add(pathField, gbc);
        return panel;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return nameField;
    }

    @Override
    protected @Nullable ValidationInfo doValidate() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) return new ValidationInfo("Name is required", nameField);
        if (settings.find(name) != null) return new ValidationInfo("A source with this name already exists", nameField);

        String path = pathField.getText().trim();
        if (path.isEmpty()) return new ValidationInfo("Select a file", pathField);
        try {
            Path p = Path.of(path);
            if (!Files.isRegularFile(p)) return new ValidationInfo("File does not exist", pathField);
            if (!SourceFileCodec.isSupported(p.getFileName().toString())) {
                return new ValidationInfo("Unsupported file type (use .env, .properties, .yaml or .yml)", pathField);
            }
        } catch (InvalidPathException e) {
            return new ValidationInfo("Invalid path", pathField);
        }
        return null;
    }

    public SourceEntry getEntry() {
        return new SourceEntry(nameField.getText().trim(), pathField.getText().trim());
    }
}
