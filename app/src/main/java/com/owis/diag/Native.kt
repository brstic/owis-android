package com.owis.diag

import com.owis.diag.usb.UsbLink

/** Thin JNI surface over the portable OWIS engine (libowis.so). Called from one worker thread only. */
object Native {
    init { System.loadLibrary("owis") }

    external fun nativeRegister(usb: UsbLink, cb: NativeCallbacks)
    external fun nativeSetup(packPaths: String, keyFile: String, reportDir: String): String
    external fun nativeKeyCount(): Int
    /** OpenPort 2.0 over USB (the Op2Usb link registered above). */
    external fun nativeConnect(): Boolean
    /** The byte link an ELM327 / vLinker is reached through (null clears it). */
    external fun nativeSetLink(link: UsbLink?)
    /** Talk to an ELM327 over the link; its version text, or "" when nothing answered. */
    external fun nativeConnectElm(): String
    external fun nativeNoBus(): Boolean
    /** Volts the ELM327 saw at the socket during the last VIN search; -1 when unknown. */
    external fun nativeVolts(): Double
    /** The last operation was ended with nativeStop. */
    external fun nativeStopped(): Boolean
    external fun nativeIsStn(): Boolean
    /** Demo mode: a simulated car answers. */
    external fun nativeUseSimulator(): Boolean
    external fun nativeDisconnect()
    external fun nativeLoadPack(path: String): Boolean
    external fun nativeDetect(): String
    external fun nativeScan(): String
    external fun nativeClearAll()
    external fun nativeModules(): String
    external fun nativeUnit(moduleIndex: Int): String
    external fun nativeClearUnit(moduleIndex: Int): Boolean
    external fun nativeFunctions(moduleIndex: Int, filter: String): String
    external fun nativeInputs(moduleIndex: Int, entry: Int): String
    external fun nativeRun(moduleIndex: Int, entry: Int, nums: DoubleArray?, texts: Array<String>?): Boolean
    external fun nativeLive(moduleIndex: Int, sel: IntArray?, rounds: Int)
    external fun nativeReadValues(moduleIndex: Int, sel: IntArray): String
    external fun nativeStop()
    /** The safety note for a function that moves or changes something ("" when none applies). */
    external fun nativeSafetyNote(moduleIndex: Int, entry: Int): String
    external fun nativeJobs(): String
    external fun nativeJobInputs(id: String): String
    external fun nativeRunJob(id: String, nums: DoubleArray?, texts: Array<String>?): Boolean
    /** PDK 3000 specialist functions: {module, platform, key, elm, demo}; module -1 when the car has no PDK known in detail. */
    external fun nativePdkInfo(): String
    /** One specialist job (see owis_jni.cpp); JSON result, progress through NativeCallbacks.onPdk. */
    external fun nativePdk(cmd: String, arg: String, dir: String): String
    /** The fault memory inside an EEPROM file (its block 6) for this software: {known, faults}. Any thread, no car needed. */
    external fun nativePdkStoredFaults(block6: ByteArray, sw: String): String
    /** MARK while the live recording runs (any thread). */
    external fun nativePdkMark()
    external fun nativeVin(): String
    external fun nativeReportHtml(): String
    external fun nativeSetRedactVin(on: Boolean)
    external fun nativeStartRecord(path: String): Boolean
    external fun nativeStopRecord()
    external fun nativeReplay(path: String): String
}
