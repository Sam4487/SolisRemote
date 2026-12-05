package com.solis.remote.core

/**
 * Remote keys and their RemoteKeyCode values. The protocol's enum uses the same numbers as
 * android.view.KeyEvent key codes.
 *
 * [repeatable] keys auto-repeat while held; the others use START_LONG / END_LONG for long press.
 */
enum class RemoteKey(val code: Int, val label: String, val repeatable: Boolean = false) {
    DPAD_UP(19, "Up", repeatable = true),
    DPAD_DOWN(20, "Down", repeatable = true),
    DPAD_LEFT(21, "Left", repeatable = true),
    DPAD_RIGHT(22, "Right", repeatable = true),
    DPAD_CENTER(23, "OK"),
    BACK(4, "Back"),
    HOME(3, "Home"),
    MENU(82, "Menu"),
    SETTINGS(176, "Settings"),
    SEARCH(84, "Search"),
    ASSIST(219, "Assistant"),
    INFO(165, "Info"),
    GUIDE(172, "Guide"),
    TV(170, "Live TV"),
    ALL_APPS(284, "All apps"),
    APP_SWITCH(187, "Recent apps"),
    CAPTIONS(175, "Subtitles"),
    AUDIO_TRACK(222, "Audio track"),
    PROG_RED(183, "Red"),
    PROG_GREEN(184, "Green"),
    PROG_YELLOW(185, "Yellow"),
    PROG_BLUE(186, "Blue"),

    MEDIA_PLAY(126, "Play"),
    MEDIA_PAUSE(127, "Pause"),
    MEDIA_PLAY_PAUSE(85, "Play/Pause"),
    MEDIA_STOP(86, "Stop"),
    MEDIA_REWIND(89, "Rewind"),
    MEDIA_FAST_FORWARD(90, "Fast forward"),
    MEDIA_NEXT(87, "Next"),
    MEDIA_PREVIOUS(88, "Previous"),
    MEDIA_RECORD(130, "Record"),

    VOLUME_UP(24, "Volume up", repeatable = true),
    VOLUME_DOWN(25, "Volume down", repeatable = true),
    VOLUME_MUTE(164, "Mute"),
    CHANNEL_UP(166, "Channel up", repeatable = true),
    CHANNEL_DOWN(167, "Channel down", repeatable = true),
    LAST_CHANNEL(229, "Last channel"),

    POWER(26, "Power"),
    SLEEP(223, "Sleep"),
    WAKEUP(224, "Wake up"),
    TV_INPUT(178, "Input"),

    DEL(67, "Delete", repeatable = true),
    ENTER(66, "Enter"),

    NUM_0(7, "0"), NUM_1(8, "1"), NUM_2(9, "2"), NUM_3(10, "3"), NUM_4(11, "4"),
    NUM_5(12, "5"), NUM_6(13, "6"), NUM_7(14, "7"), NUM_8(15, "8"), NUM_9(16, "9");

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: Int): RemoteKey? = byCode[code]
        fun digit(d: Int): RemoteKey {
            require(d in 0..9)
            return entries.first { it.name == "NUM_$d" }
        }
    }
}
