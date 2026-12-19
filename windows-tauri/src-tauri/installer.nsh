; Mero's own playlist files open in Mero. Music files only get Mero under "Open with": what opens them by default stays
; whatever the person chose.

!macro MERO_OPEN_WITH EXT
  WriteRegStr SHCTX "Software\Classes\.${EXT}\OpenWithProgids" "Mero.Audio" ""
!macroend

!macro MERO_NO_OPEN_WITH EXT
  DeleteRegValue SHCTX "Software\Classes\.${EXT}\OpenWithProgids" "Mero.Audio"
!macroend

!macro MERO_FOR_EACH DO
  !insertmacro ${DO} mp3
  !insertmacro ${DO} m4a
  !insertmacro ${DO} flac
  !insertmacro ${DO} wav
  !insertmacro ${DO} ogg
  !insertmacro ${DO} opus
!macroend

!macro MERO_TELL_EXPLORER
  System::Call 'shell32::SHChangeNotify(i 0x08000000, i 0, p 0, p 0)'
!macroend

!macro NSIS_HOOK_POSTINSTALL
  WriteRegStr SHCTX "Software\Classes\Mero.Playlist" "" "Mero playlist"
  WriteRegStr SHCTX "Software\Classes\Mero.Playlist\DefaultIcon" "" "$INSTDIR\${MAINBINARYNAME}.exe,0"
  WriteRegStr SHCTX "Software\Classes\Mero.Playlist\shell\open\command" "" '"$INSTDIR\${MAINBINARYNAME}.exe" "%1"'
  WriteRegStr SHCTX "Software\Classes\.mero" "" "Mero.Playlist"

  WriteRegStr SHCTX "Software\Classes\Mero.Audio" "" "Music"
  WriteRegStr SHCTX "Software\Classes\Mero.Audio\DefaultIcon" "" "$INSTDIR\${MAINBINARYNAME}.exe,0"
  WriteRegStr SHCTX "Software\Classes\Mero.Audio\shell\open\command" "" '"$INSTDIR\${MAINBINARYNAME}.exe" "%1"'
  !insertmacro MERO_FOR_EACH MERO_OPEN_WITH
  !insertmacro MERO_TELL_EXPLORER
!macroend

!macro NSIS_HOOK_POSTUNINSTALL
  DeleteRegKey SHCTX "Software\Classes\Mero.Playlist"
  DeleteRegKey SHCTX "Software\Classes\Mero.Audio"
  DeleteRegKey SHCTX "Software\Classes\.mero"
  !insertmacro MERO_FOR_EACH MERO_NO_OPEN_WITH
  !insertmacro MERO_TELL_EXPLORER
!macroend
