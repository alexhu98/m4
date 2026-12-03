package com.prettygoodcomputing.m4.testing

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Covers(vararg val rows: Int)
