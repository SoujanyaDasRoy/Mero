//! Voice search with Windows' own speech recognition (the engine behind voice typing): no model to download and no
//! prompt of its own. It listens through the microphone Windows picks, tells the window the words as they firm up
//! (`voice-heard`), and answers with the final words when the person stops speaking.

use std::sync::{Arc, Mutex};

use tauri::{AppHandle, Emitter};
use windows::Foundation::{TimeSpan, TypedEventHandler};
use windows_future::IAsyncOperation;
use windows::Media::SpeechRecognition::{
    SpeechRecognitionHypothesisGeneratedEventArgs, SpeechRecognitionResult, SpeechRecognitionResultStatus, SpeechRecognitionScenario,
    SpeechRecognitionTopicConstraint, SpeechRecognizer,
};
use windows::Win32::System::Com::{CoInitializeEx, COINIT_MULTITHREADED};

use crate::commands::Failure;

/// The listening in progress, so the button can stop it.
static LISTENING: Mutex<Option<IAsyncOperation<SpeechRecognitionResult>>> = Mutex::new(None);

const SECOND: i64 = 10_000_000; // TimeSpan counts 100 ns

/// What went wrong, as a word the window turns into advice: `privacy` (online speech recognition is off in Windows),
/// `mic` (no access to the microphone), `silence` (nothing was said), or Windows' own message.
fn trouble(e: windows::core::Error) -> Failure {
    Failure(match e.code().0 as u32 {
        0x8004_5509 | 0x8004_503A => "privacy".to_string(),
        0x8007_0005 => "mic".to_string(),
        _ => e.message(),
    })
}

fn hear(app: &AppHandle) -> Result<String, Failure> {
    unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).ok().ok() }; // already started on this thread is fine
    let recognizer = SpeechRecognizer::new().map_err(trouble)?;
    let topic = SpeechRecognitionTopicConstraint::Create(SpeechRecognitionScenario::WebSearch, &"search".into()).map_err(trouble)?;
    recognizer.Constraints().map_err(trouble)?.Append(&topic).map_err(trouble)?;
    let compiled = recognizer.CompileConstraintsAsync().map_err(trouble)?.join().map_err(trouble)?;
    if compiled.Status().map_err(trouble)? != SpeechRecognitionResultStatus::Success {
        return Err(Failure("privacy".into()));
    }
    let timeouts = recognizer.Timeouts().map_err(trouble)?;
    timeouts.SetInitialSilenceTimeout(TimeSpan { Duration: 7 * SECOND }).map_err(trouble)?;
    timeouts.SetEndSilenceTimeout(TimeSpan { Duration: SECOND + SECOND / 5 }).map_err(trouble)?;

    let heard = Arc::new(Mutex::new(String::new()));
    let (tell, keep) = (app.clone(), heard.clone());
    recognizer
        .HypothesisGenerated(&TypedEventHandler::new(move |_, args: windows::core::Ref<SpeechRecognitionHypothesisGeneratedEventArgs>| {
            if let Some(args) = args.as_ref() {
                let words = args.Hypothesis()?.Text()?.to_string();
                *keep.lock().unwrap() = words.clone();
                let _ = tell.emit("voice-heard", words);
            }
            Ok(())
        }))
        .map_err(trouble)?;

    let listening = recognizer.RecognizeAsync().map_err(trouble)?;
    *LISTENING.lock().unwrap() = Some(listening.clone());
    let outcome = listening.join();
    LISTENING.lock().unwrap().take();
    let _ = recognizer.Close();

    let words = match outcome {
        Ok(result) if result.Status().map_err(trouble)? == SpeechRecognitionResultStatus::Success => result.Text().map_err(trouble)?.to_string(),
        Ok(_) => String::new(),
        Err(e) if e.code().0 as u32 == 0x8000_0013 || e.code().0 as u32 == 0x8000_0004 => heard.lock().unwrap().clone(), // stopped by the person: keep what was heard
        Err(e) => return Err(trouble(e)),
    };
    if words.trim().is_empty() { Err(Failure("silence".into())) } else { Ok(words) }
}

#[tauri::command]
pub async fn listen(app: AppHandle) -> Result<String, Failure> {
    tauri::async_runtime::spawn_blocking(move || hear(&app)).await.map_err(|e| Failure(e.to_string()))?
}

/// The person tapped the microphone again: stop listening and search for what was heard so far.
#[tauri::command]
pub fn stop_listening() {
    if let Some(listening) = LISTENING.lock().unwrap().as_ref() {
        let _ = listening.Cancel();
    }
}

/// Windows' page for turning online speech recognition on.
#[tauri::command]
pub fn open_speech_settings() {
    use std::os::windows::process::CommandExt;
    let _ = std::process::Command::new("cmd").args(["/C", "start", "", "ms-settings:privacy-speech"]).creation_flags(0x0800_0000).spawn();
}
