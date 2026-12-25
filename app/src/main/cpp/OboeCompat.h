// SPDX-License-Identifier: MIT
#pragma once

/**
 * @file OboeCompat.h
 * @brief Selects the real Google Oboe header on Android or the host test stub under OBOE_HOST_TEST.
 */
#ifdef OBOE_HOST_TEST
#include "oboe_host_stub.h"
#else
#include <oboe/Oboe.h>
#endif
