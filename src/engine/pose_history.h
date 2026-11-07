#pragma once
#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>

namespace bd::engine {
// Render-only snapshots. The native previous-render buffers can roll forward
// between logic updates; freeze a pair for the entire logic tick instead.
template<std::size_t Capacity> struct PoseHistory {
  std::array<float,Capacity> previous{};
  std::array<float,Capacity> current{};
  std::uint64_t tick=0;
  std::size_t count=0;
  bool valid=false;
  bool snapped=true;

  template<class Read> bool Capture(std::uint64_t now,std::size_t size,Read read,bool cut=false) {
    if(size==0||size>Capacity){valid=false;return false;}
    if(valid&&tick==now&&count==size)return true;
    const bool reset=!valid||count!=size||now!=tick+1||cut;
    if(!reset)previous=current;
    for(std::size_t i=0;i<size;++i){
      const float v=read(i);
      if(!std::isfinite(v)){valid=false;return false;}
      current[i]=v;
    }
    if(reset)previous=current;
    tick=now;count=size;valid=true;snapped=reset;
    return true;
  }
  float At(std::size_t i,float alpha)const {
    return previous[i]+(current[i]-previous[i])*alpha;
  }
};
}
