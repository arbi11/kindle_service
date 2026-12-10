import {build} from 'esbuild';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const agent=path.dirname(fileURLToPath(import.meta.url));
const root=path.dirname(agent),assets=path.join(root,'android/app/src/main/assets');
const result=await build({absWorkingDir:root,entryPoints:['agent/android.mjs'],bundle:true,platform:'browser',target:'es2022',format:'iife',globalName:'QuibAgent',legalComments:'eof',metafile:true,outfile:path.join(assets,'meeting-agent.js')});
const packages=new Map();
for(const input of Object.keys(result.metafile.inputs)){
 let dir=path.dirname(path.resolve(root,input));
 while(dir.startsWith(path.join(agent,'node_modules')+path.sep)){
  const manifest=path.join(dir,'package.json');
  if(fs.existsSync(manifest)){
   const pkg=JSON.parse(fs.readFileSync(manifest,'utf8'));
   if(pkg.name&&pkg.version){packages.set(pkg.name,{...pkg,dir});break;}
  }
  dir=path.dirname(dir);
 }
}
const notices=['quib27 Android — third-party JavaScript notices','The application is proprietary. The following bundled dependencies retain their own licenses.'];
for(const pkg of [...packages.values()].sort((a,b)=>a.name.localeCompare(b.name))){
 notices.push(`\n${'='.repeat(72)}\n${pkg.name} ${pkg.version}\nLicense: ${typeof pkg.license==='string'?pkg.license:JSON.stringify(pkg.license||'See package notice')}`);
 for(const file of fs.readdirSync(pkg.dir))if(/^(license|copying|notice)/i.test(file)&&fs.statSync(path.join(pkg.dir,file)).isFile())notices.push(fs.readFileSync(path.join(pkg.dir,file),'utf8'));
}
notices.push(fs.readFileSync(path.join(root,'android/THIRD_PARTY_NOTICES.md'),'utf8'));
fs.writeFileSync(path.join(assets,'third-party.txt'),notices.join('\n\n')+'\n');
console.log(`Bundled Android Pi engine and notices for ${packages.size} JavaScript packages.`);
