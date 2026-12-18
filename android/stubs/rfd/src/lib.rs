//! Android has no desktop file dialogs: every dialog answers as if cancelled.
use std::path::{Path, PathBuf};

#[derive(Default, Clone)]
pub struct FileDialog;

impl FileDialog {
    pub fn new() -> Self {
        Self
    }
    pub fn set_title(self, _t: impl Into<String>) -> Self {
        self
    }
    pub fn add_filter(self, _name: impl Into<String>, _ext: &[impl ToString]) -> Self {
        self
    }
    pub fn set_directory<P: AsRef<Path>>(self, _p: P) -> Self {
        self
    }
    pub fn set_file_name(self, _n: impl Into<String>) -> Self {
        self
    }
    pub fn pick_file(self) -> Option<PathBuf> {
        None
    }
    pub fn pick_files(self) -> Option<Vec<PathBuf>> {
        None
    }
    pub fn pick_folder(self) -> Option<PathBuf> {
        None
    }
    pub fn save_file(self) -> Option<PathBuf> {
        None
    }
}

#[derive(Clone, Copy, Debug, Default)]
pub enum MessageLevel {
    #[default]
    Info,
    Warning,
    Error,
}

#[derive(Clone, Debug, Default)]
pub enum MessageButtons {
    #[default]
    Ok,
    OkCancel,
    YesNo,
    YesNoCancel,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum MessageDialogResult {
    Ok,
    Cancel,
    Yes,
    No,
}

#[derive(Default, Clone)]
pub struct MessageDialog;

impl MessageDialog {
    pub fn new() -> Self {
        Self
    }
    pub fn set_level(self, _l: MessageLevel) -> Self {
        self
    }
    pub fn set_title(self, _t: impl Into<String>) -> Self {
        self
    }
    pub fn set_description(self, _d: impl Into<String>) -> Self {
        self
    }
    pub fn set_buttons(self, _b: MessageButtons) -> Self {
        self
    }
    pub fn show(self) -> MessageDialogResult {
        MessageDialogResult::Ok
    }
}
