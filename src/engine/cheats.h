// SPDX-License-Identifier: BSD-3-Clause
#pragma once
#include <rex/types.h>
namespace bd::engine::Cheats {
enum : u32 { Health=1, Magic=2, Money=4, AllItems=8, Experience=16, RefillItems=32, SkillPoints=64, WeakEnemies=128, Cleanse=256, NoContact=512, FieldSpeed=1024, GoldGain=2048, Power=4096, Medals=8192 };
u32 Mask();
bool Set(u32 flag,bool enabled);
void ExtraTick(u32 mask);
void BattleTick();
void Tick(); // Guest logic thread only, never JNI or the render thread.
}
