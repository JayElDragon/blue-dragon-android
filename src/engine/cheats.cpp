// SPDX-License-Identifier: BSD-3-Clause
#include "engine/cheats.h"
#include "engine/game.h"
#include "core/logging.h"
#include "core/memory_helpers.h"
#include <algorithm>
#include <array>
#include <atomic>
#include <limits>
#include <rex/hook.h>

namespace bd::engine::Cheats {
namespace {
std::atomic<u32> enabled{0};
constexpr u32 kAllowed=Health|Magic|Money|AllItems|Experience|RefillItems|SkillPoints|WeakEnemies|Cleanse|NoContact|FieldSpeed|GoldGain|Power|Medals;
// Item categories 1,2,4,5 from the shipped table. Category 3 is story/quest
// content and is deliberately excluded. IDs must ALSO exist in the live table.
constexpr u32 regularIds[]={1,2,3,4,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,31,32,33,34,35,36,37,38,39,40,41,42,43,44,45,46,48,49,50,51,52,53,54,55,56,57,58,59,60,61,62,63,64,66,67,68,69,71,73,74,75,77,78,80,81,83,84,85,86,87,88,94,95,96,97,98,99,100,101,103,104,105,106,107,108,109,110,111,112,113,114,115,116,117,118,119,120,121,122,123,124,125,126,127,128,129,130,131,132,133,134,135,136,137,138,139,140,141,142,143,144,145,146,147,148,149,150,151,152,153,154,155,156,157,158,159,160,161,162,163,164,165,166,167,168,171,172,173,174,175,176,177,178,179,180,181,193,194,195,201,202,203,204,208,216,217,218,220,231,235,236,237,238,239,240,241,242,243,244,245,246,247,248,249,250,251,252,253,254,255,256,257,258,259,260,261,262,263,264,265,266,267,268,269,270,271,272,273,274,275,276,277,278,279,280,281,282,283,284,285,286,287,288,289,290,291,292,293,294,295,296,297,298,299,300,301,302,303,304,305,306,307,308,309,310,311,312,313,314,315,316,317,318,319,320,321,322,323,324,327,328,329,330,331,332,333,334,335,336,337,338,339,340,341,342,343,344,345,346,347,348,349,350,351,352,353,354,355,356,357,358,359,360,361,362,363,364,365,366,367,368,369,370,371,372,373,374,375,408,409,410,411,412,413,414,415,416,417,430};
bool Regular(u32 id){return std::binary_search(std::begin(regularIds),std::end(regularIds),id);}
void FillInventory(bool addMissing){
  auto inventory=Game::Get().Inventory();
  if(!inventory)return;
  const u32 table=mem::try_load<u32>(0x82DC9AF0),count=mem::try_load<u32>(0x82DC9AF4);
  if(!table||!count||count>8192)return;
  std::array<bool,512> valid{},owned{};
  for(u32 i=0;i<count;i++){
    const u32 id=mem::try_load<u32>(table+i*100+20);
    if(id<valid.size()&&Regular(id))valid[id]=true;
  }
  std::array<size_t,512> empty{};size_t freeCount=0;
  for(size_t slot=0;slot<inventory.SlotCount();slot++){
    const auto item=inventory.At(slot);
    if(!item.id){empty[freeCount++]=slot;continue;}
    if(item.id<owned.size())owned[item.id]=true;
    if(item.id<valid.size()&&valid[item.id]&&item.count!=99)inventory.SetAt(slot,item.id,99);
  }
  size_t added=0;
  if(addMissing)for(u32 id:regularIds)if(id<valid.size()&&valid[id]&&!owned[id]&&freeCount){if(inventory.SetAt(empty[--freeCount],id,99)){owned[id]=true;++added;}}
  if(added)BD_INFO("[cheats] added {} regular items; inventory now {} occupied slots",added,inventory.UsedCount());
}
}
u32 Mask(){return enabled.load(std::memory_order_relaxed);}
bool Set(u32 flag,bool on){
  if(!flag||(flag&(flag-1))||(flag&~kAllowed))return false;
  if(on)enabled.fetch_or(flag,std::memory_order_relaxed);else enabled.fetch_and(~flag,std::memory_order_relaxed);
  BD_INFO("[cheats] flag {} {} (mask {})",flag,on?"on":"off",Mask());return true;
}
void Tick(){
  const u32 mask=Mask();ExtraTick(mask);if(!mask)return;
  const auto& game=Game::Get();
  // Loader+0x88 is the allocated loading-screen task, which stays non-null
  // during normal play on Android. It is not a visibility/loading flag.
  if(!game.IsReady()||!game.FieldGameplayActive()||game.IsLoading()||game.FieldState()==5)return;
  if(mask&(Health|Magic)){
    auto roster=game.Roster();
    for(size_t i=0,n=std::min<size_t>(roster.Size(),16);i<n;i++){
      auto c=roster.At(i);if(!c)continue;
      if((mask&Health)&&c.HP()>0&&c.HP()<c.MaxHP())c.SetHP(c.MaxHP());
      if((mask&Magic)&&c.MP()<c.MaxMP())c.SetMP(c.MaxMP());
    }
  }
  // Inventory changes run once per second at 30 logic steps, not per render.
  static unsigned inventoryTick=0;
  if(++inventoryTick<60)return;inventoryTick=0; // Called before and after each step.
  if(mask&Money){auto inventory=game.Inventory();if(inventory&&inventory.Gold()!=99999999){const u32 before=inventory.Gold();if(inventory.SetGold(99999999))BD_INFO("[cheats] gold {} -> {}",before,inventory.Gold());}}
  if(mask&Medals){
    // bdScriptOpMedalChange reads ItemSaveData+4100 and clamps to 9999.
    const u32 inventory=mem::try_load<u32>(0x82DC9A7C);
    if(inventory&&mem::try_load<u32>(inventory+0x1004)!=9999&&mem::try_store<u32>(inventory+0x1004,9999))BD_INFO("[cheats] medals -> 9999");
  }
  if(mask&(AllItems|RefillItems))FillInventory((mask&AllItems)!=0);
}
}

// Original positive-EXP award routine: adds r4 to PlayerChara+0x1B04, then
// executes the original growth-table level-up loop. Do not write EXP directly.
REX_EXTERN(__imp__sub_823B3CD0);
REX_HOOK_RAW(sub_823B3CD0){
  using namespace bd::engine;
  if((Cheats::Mask()&Cheats::Experience)&&ctx.r4.s32>0&&ctx.r3.u32>=kNodeChara&&
     Game::Get().Battle().IsActive()&&Game::Get().Roster().Contains(ctx.r3.u32-kNodeChara)){
    const auto c=PlayableCharacter::FromAddress(ctx.r3.u32-kNodeChara);
    const u64 room=static_cast<u64>(std::numeric_limits<i32>::max())-std::min<u32>(c.Exp(),std::numeric_limits<i32>::max());
    const u32 award=static_cast<u32>(std::min<u64>(static_cast<u64>(ctx.r4.u32)*10,room));
    BD_INFO("[cheats] EXP award {} -> {}",ctx.r4.u32,award);ctx.r4.u64=award;
  }
  __imp__sub_823B3CD0(ctx,base);
}
