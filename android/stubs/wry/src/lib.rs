//! Android signs in through the activity's own WebView (Kotlin), not wry: only the
//! builder type that `proxy::webview` takes and returns is here.
use std::marker::PhantomData;

pub struct WebViewBuilder<'a>(PhantomData<&'a ()>);
