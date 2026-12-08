package com.kotori.ytsub

/** 一条带时间轴的字幕。[translation] 只给模拟演示用（预置译文），真实场景由大模型翻译。 */
data class Cue(val startMs: Long, val endMs: Long, val source: String, val translation: String? = null)
