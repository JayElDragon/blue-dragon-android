// SPDX-License-Identifier: BSD-3-Clause
#include "engine/cheats.h"
#include "engine/game.h"
#include "core/memory_helpers.h"
#include "core/logging.h"
#include <algorithm>
#include <cmath>
#include <limits>
#include <vector>
#include <rex/hook.h>

namespace bd::engine::Cheats {
namespace {
constexpr u32 kParams=kNodeChara+offsetof(Chara_t,params);
struct PowerState {u32 node,uid,attack,magic,lastAttack,lastMagic;};
std::vector<PowerState> powers; // Only read/written by the guest logic thread.
bool goldTracked=false;
bool speedReported=false,contactReported=false;
u32 goldBase=0,lastGold=0;
bool FieldReady(){const auto& g=Game::Get();return g.IsReady()&&g.FieldGameplayActive()&&!g.IsLoading()&&g.FieldControllerLive()&&g.FieldState()!=5&&!EventScenePlaying()&&!SofdecMoviePlaying()&&!g.Battle().IsActive();}
void RestoreStat(u32 address,u32 original,u32 boosted){if(mem::try_load<u32>(address)==boosted)mem::try_store<u32>(address,original);}
void BoostStat(u32 address,u32& original,u32& last){
  const u32 current=mem::try_load<u32>(address);
  // Recalculation from equipment/level-ups replaces the base; never compound ×3.
  if(current!=last)original=current;
  last=static_cast<u32>(std::min<u64>(static_cast<u64>(original)*3,9999));
  mem::try_store<u32>(address,last);
}
}

void ExtraTick(u32 mask){
  if(!(mask&FieldSpeed))speedReported=false;
  if(!(mask&NoContact))contactReported=false;
  if(!(mask&GoldGain))goldTracked=false;
  if(!(mask&(SkillPoints|WeakEnemies|Cleanse|NoContact|FieldSpeed|GoldGain|Power))&&powers.empty())return;
  const auto& game=Game::Get();
  if(!game.IsReady()||!game.FieldGameplayActive()||game.IsLoading()||game.FieldState()==5){goldTracked=false;return;}
  const auto roster=game.Roster();
  const bool powerActive=(mask&Power)&&game.Battle().IsActive();
  for(auto it=powers.begin();it!=powers.end();){
    const auto c=PlayableCharacter::FromAddress(it->node);
    if(!roster.Contains(it->node)||c.UniqueId()!=it->uid){it=powers.erase(it);continue;}
    if(!powerActive){
      RestoreStat(it->node+kParams+offsetof(CharaBattleParams_t,attack),it->attack,it->lastAttack);
      RestoreStat(it->node+kParams+offsetof(CharaBattleParams_t,magicAttack),it->magic,it->lastMagic);
      it=powers.erase(it);
    }else ++it;
  }
  if(powerActive||(mask&Cleanse))for(size_t i=0,n=std::min<size_t>(roster.Size(),16);i<n;i++){
    const auto c=roster.At(i);if(!c)continue;
    if(powerActive){
      auto found=std::find_if(powers.begin(),powers.end(),[&](const PowerState& p){return p.node==c.Address();});
      if(found==powers.end()){
        const auto stats=c.Stats();BD_INFO("[cheats] battle power actor {:08X}: attack {} -> {}, magic {} -> {}",c.Address(),stats.attack,std::min<u64>(static_cast<u64>(stats.attack)*3,9999),stats.magicAttack,std::min<u64>(static_cast<u64>(stats.magicAttack)*3,9999));powers.push_back({c.Address(),c.UniqueId(),stats.attack,stats.magicAttack,stats.attack,stats.magicAttack});found=std::prev(powers.end());
      }
      BoostStat(c.Address()+kParams+offsetof(CharaBattleParams_t,attack),found->attack,found->lastAttack);
      BoostStat(c.Address()+kParams+offsetof(CharaBattleParams_t,magicAttack),found->magic,found->lastMagic);
    }
    if(mask&Cleanse){
      constexpr u32 removable=0x1DF; // sleep,dizzy,panic,paralyze,stun,poison,kelolon,stink.
      const u32 status=c.StatusFlags();
      if(status&removable){
        BD_INFO("[cheats] clear status actor {:08X}: {:X} -> {:X}",c.Address(),status,status&~removable);
        mem::try_store<u32>(c.Address()+kParams+offsetof(CharaBattleParams_t,statusFlags),status&~removable);
        mem::try_store<u32>(c.Address()+kParams+offsetof(CharaBattleParams_t,paralyzeTurns),0);
        mem::try_store<u32>(c.Address()+kParams+offsetof(CharaBattleParams_t,stunTurns),0);
      }
    }
  }
  if(mask&GoldGain){
    auto inventory=game.Inventory();
    const u32 root=mem::try_load<u32>(0x82DC9A7C);
    if(!inventory||!root){goldTracked=false;return;}
    const u32 current=inventory.Gold();
    if(goldTracked&&root==goldBase&&current>lastGold&&!(mask&Money)){
      const u32 total=static_cast<u32>(std::min<u64>(static_cast<u64>(lastGold)+static_cast<u64>(current-lastGold)*10,99999999));
      if(inventory.SetGold(total))BD_INFO("[cheats] gold gain {} -> {} (balance {})",current-lastGold,total-lastGold,total);
    }
    goldBase=root;lastGold=inventory.Gold();goldTracked=true;
  }
}

void BattleTick(){
  if(!(Mask()&WeakEnemies))return;
  const auto battle=Game::Get().Battle();
  if(!battle.IsActive()||!battle.HasManager()||!battle.ResourcesLoaded()||battle.Phase()!=1)return;
  for(size_t i=0,n=std::min<size_t>(battle.EnemyCount(),64);i<n;i++){
    const auto enemy=battle.EnemyAt(i);
    if(enemy&&enemy.HP()>1){const u32 before=enemy.HP();if(mem::try_store<u32>(enemy.Address()+kParams+offsetof(CharaBattleParams_t,curHP),1))BD_INFO("[cheats] enemy {:08X} HP {} -> 1",enemy.Address(),before);}
  }
}
}

REX_EXTERN(__imp__sub_823B4528);
REX_HOOK_RAW(sub_823B4528){
  using namespace bd::engine;
  if((Cheats::Mask()&Cheats::SkillPoints)&&ctx.r5.s32>0&&ctx.r4.u32<kCharaClassCount&&ctx.r3.u32>=kNodeChara&&
     Game::Get().Battle().IsActive()&&Game::Get().Roster().Contains(ctx.r3.u32-kNodeChara)){
    const auto c=PlayableCharacter::FromAddress(ctx.r3.u32-kNodeChara);
    const u32 sp=c.ClassSP(static_cast<CharaClass>(ctx.r4.u32));
    const u64 room=static_cast<u64>(std::numeric_limits<i32>::max())-std::min<u32>(sp,std::numeric_limits<i32>::max());
    const u32 award=static_cast<u32>(std::min<u64>(static_cast<u64>(ctx.r5.u32)*10,room));
    BD_INFO("[cheats] SP award {} -> {}",ctx.r5.u32,award);ctx.r5.u64=award;
  }
  __imp__sub_823B4528(ctx,base);
}

// These two original routines receive the field avatar, not a roster PlyTask.
// Only the field player's contact detector is suppressed. Script opcodes and
// bdBattleEncounterBegin retain their original paths for forced/story battles.
REX_EXTERN(__imp__bdPlayerFieldCheckEncounter);
REX_HOOK_RAW(bdPlayerFieldCheckEncounter){
  using namespace bd::engine;
  if((Cheats::Mask()&Cheats::NoContact)&&Cheats::FieldReady()&&ctx.r3.u32!=0){if(!Cheats::contactReported){BD_INFO("[cheats] field contact detection suppressed for actor {:08X}; scripted encounter entry remains active",ctx.r3.u32);Cheats::contactReported=true;}ctx.r3.u64=0;return;}
  __imp__bdPlayerFieldCheckEncounter(ctx,base);
}

// Field input -> Chara movement. r3 is Chara (PlyTask+0x70), not the
// NpcTask handled by the misleading bdPlayerFieldMovementUpdate name.
namespace {thread_local bool g_fastPlayerInput=false;thread_local bool g_fastPlayerStep=false;}
REX_EXTERN(__imp__sub_822BA900);
REX_HOOK_RAW(sub_822BA900){
  using namespace bd::engine;
  const bool before=g_fastPlayerInput;
  g_fastPlayerInput=ctx.r4.u32==0&&
    ctx.r3.u32>=kNodeChara&&Game::Get().Roster().Contains(ctx.r3.u32-kNodeChara)&&Cheats::FieldReady();
  __imp__sub_822BA900(ctx,base);
  g_fastPlayerInput=before;
}

REX_EXTERN(__imp__sub_822BAF58);
REX_HOOK_RAW(sub_822BAF58){
  using namespace bd::engine;
  const bool before=g_fastPlayerStep;
  // The original computes speed from GameSettings+780, two area multipliers,
  // the walk button and analog magnitude. Keep the game's clock/units but
  // normalize walking/area penalties during normal exploration; the optional cheat adds its extra multiplier.
  const float normal=bd::mem::try_load<float>(0x82DF0000u-15760u+780u);
  g_fastPlayerStep=g_fastPlayerInput&&std::isfinite(ctx.f1.f64)&&ctx.f1.f64>0.15&&
    ctx.f1.f64<=1.5&&std::isfinite(normal)&&normal>0&&normal<=10;
  if(g_fastPlayerStep){
    const double old=ctx.f2.f64;const bool boost=(Cheats::Mask()&Cheats::FieldSpeed)!=0;
    ctx.f1.f64=1.0;ctx.f2.f64=normal*1.1f*(boost?1.75f:1.0f);
    static thread_local u32 reportedActor=0;static thread_local int reportedBoost=-1;
    if(reportedActor!=ctx.r3.u32||reportedBoost!=int(boost)){BD_INFO("[movement] constant player run Chara={:08X}: input speed {} -> {}, normal {}, boost={}; full analog, no turn slowdown, original collision",ctx.r3.u32,old,ctx.f2.f64,normal,boost);reportedActor=ctx.r3.u32;reportedBoost=int(boost);}
  }
  __imp__sub_822BAF58(ctx,base);
  g_fastPlayerStep=before;
}

// At the merge after the native turning penalty, before horizontal speed is
// stored or passed to collision resolution. f11 is the unpenalized step.
void bdCheatConstantRunStep(PPCRegister& f0,PPCRegister& f11){
  if(g_fastPlayerStep&&std::isfinite(f11.f64)&&f11.f64>=0)f0.f64=f11.f64;
}
