/* Draws triangles from straight ahead and keeps the nearest one for every pixel: its group, its part, its depth and where it faces. */
#include <math.h>
#include <stdint.h>
void raster(const float*P,const float*N,const uint8_t*G,const uint16_t*I,long n,int W,int H,float s,float x0,float z1,int dir,float*depth,float*nor,uint8_t*gid,uint16_t*pid,const uint8_t*use){
 for(long t=0;t<n;t++){ if(!use[t])continue; const float*p=P+t*9,*q=N+t*9; float x[3],y[3],d[3];
  for(int i=0;i<3;i++){ x[i]=(dir<0?p[i*3]-x0:-p[i*3]-x0)*s; y[i]=(z1-p[i*3+2])*s; d[i]=p[i*3+1]*dir; } // bigger d is nearer
  float a=(x[1]-x[0])*(y[2]-y[0])-(x[2]-x[0])*(y[1]-y[0]); if(fabsf(a)<1e-9f)continue;
  int l=(int)floorf(fminf(x[0],fminf(x[1],x[2]))),r=(int)ceilf(fmaxf(x[0],fmaxf(x[1],x[2]))),u=(int)floorf(fminf(y[0],fminf(y[1],y[2]))),b=(int)ceilf(fmaxf(y[0],fmaxf(y[1],y[2])));
  if(l<0)l=0; if(u<0)u=0; if(r>W-1)r=W-1; if(b>H-1)b=H-1; float ia=1/a;
  for(int j=u;j<=b;j++)for(int i=l;i<=r;i++){ float px=i+.5f,py=j+.5f;
   float w1=((px-x[0])*(y[2]-y[0])-(x[2]-x[0])*(py-y[0]))*ia,w2=((x[1]-x[0])*(py-y[0])-(px-x[0])*(y[1]-y[0]))*ia,w0=1-w1-w2;
   if(w0<-1e-4f||w1<-1e-4f||w2<-1e-4f)continue; float z=w0*d[0]+w1*d[1]+w2*d[2]; long k=(long)j*W+i;
   if(z>depth[k]){ depth[k]=z; gid[k]=G[t]; pid[k]=I[t]; for(int c=0;c<3;c++) nor[k*3+c]=w0*q[c]+w1*q[3+c]+w2*q[6+c]; } } } }
