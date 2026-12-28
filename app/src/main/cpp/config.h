/* Minimal config for LAME 3.99.5 encoder-only builds with Clang/GCC. */
#ifndef SONORA_LAME_CONFIG_H
#define SONORA_LAME_CONFIG_H

#include <stdint.h>

#define STDC_HEADERS 1
#define HAVE_ERRNO_H 1
#define HAVE_FCNTL_H 1
#define HAVE_LIMITS_H 1
#define HAVE_STDINT_H 1
#define HAVE_STDLIB_H 1
#define HAVE_STRING_H 1

typedef float ieee754_float32_t;
typedef double ieee754_float64_t;
typedef long double ieee854_float80_t;

#define PACKAGE "lame"
#define VERSION "3.99.5"

#endif
